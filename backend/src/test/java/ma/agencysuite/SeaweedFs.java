package ma.agencysuite;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.time.Duration;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.checksums.RequestChecksumCalculation;
import software.amazon.awssdk.core.checksums.ResponseChecksumValidation;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.Transferable;
import org.testcontainers.utility.DockerImageName;

/**
 * SeaweedFS reel pour les tests de stockage (Testcontainers), dans la meme version figee que
 * deploy/docker-compose.yml et deploy/recette/compose.yaml, <b>avec identite S3</b> comme partout :
 * un acces anonyme ou une mauvaise cle est refuse. Meme principe que les piles : identite limitee au
 * seul compartiment (Read, Write, List), compartiment cree par une etape d'initialisation
 * ({@code weed shell}, commande {@code s3.bucket.create}), jamais par l'application.
 *
 * <p>Un seul conteneur par JVM de test, partage par tous les contextes Spring (Ryuk l'arrete a la fin).
 * Aucun secret : cles fictives, valables seulement pour ce conteneur jetable.
 */
public final class SeaweedFs {

    /** Meme version que les piles Compose (CLAUDE.md : jamais latest). */
    public static final String IMAGE = "chrislusf/seaweedfs:4.56";
    public static final String BUCKET = "agencysuite-test";
    public static final String ACCESS_KEY = "test-access-key";
    public static final String SECRET_KEY = "test-secret-key-for-testcontainers-only";

    /**
     * Seconde identite, au format des cles que documente deploy/README.md : cle d'acces en Base64 « URL »
     * (alphabet sans slash, ni plus, ni egal : la cle d'acces entre dans la portee de signature
     * {@code cle/date/region/s3/aws4_request}, un slash la rend illisible) et cle secrete en Base64 standard
     * (avec {@code +}, {@code /} et {@code =}). Valeurs fictives.
     */
    public static final String BASE64_ACCESS_KEY = "dGVzdC1hY2Nlc3Mta2V5LWJhc2U2NHVybA";
    public static final String BASE64_SECRET_KEY = "q+/BkNf0xYz1+/AbCdEfGhIjKlMnOpQrStUvWxYz0w==";

    private static final int S3_PORT = 8333;

    private static GenericContainer<?> container;

    private SeaweedFs() {
    }

    public static synchronized String endpoint() {
        start();
        return "http://" + container.getHost() + ":" + container.getMappedPort(S3_PORT);
    }

    /** Client S3 de test avec l'identite du compartiment (ou d'autres cles, pour tester un refus). */
    public static S3Client client(String accessKey, String secretKey) {
        return S3Client.builder()
                .endpointOverride(URI.create(endpoint()))
                .region(Region.US_EAST_1)
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create(accessKey, secretKey)))
                .forcePathStyle(true)
                .requestChecksumCalculation(RequestChecksumCalculation.WHEN_REQUIRED)
                .responseChecksumValidation(ResponseChecksumValidation.WHEN_REQUIRED)
                .build();
    }

    private static synchronized void start() {
        if (container != null) {
            return;
        }
        String identities = """
                {"identities": [
                  {"name": "agencysuite-backend",
                   "credentials": [{"accessKey": "%1$s", "secretKey": "%2$s"}],
                   "actions": ["Read:%3$s", "Write:%3$s", "List:%3$s"]},
                  {"name": "agencysuite-backend-base64",
                   "credentials": [{"accessKey": "%4$s", "secretKey": "%5$s"}],
                   "actions": ["Read:%3$s", "Write:%3$s", "List:%3$s"]}]}
                """.formatted(ACCESS_KEY, SECRET_KEY, BUCKET, BASE64_ACCESS_KEY, BASE64_SECRET_KEY);
        GenericContainer<?> started = new GenericContainer<>(DockerImageName.parse(IMAGE))
                .withCommand("server", "-s3", "-s3.config=/etc/seaweedfs/s3.json", "-dir=/data")
                .withCopyToContainer(Transferable.of(identities), "/etc/seaweedfs/s3.json")
                .withExposedPorts(S3_PORT)
                .waitingFor(Wait.forHttp("/healthz").forPort(S3_PORT).withStartupTimeout(Duration.ofMinutes(2)));
        started.start();
        try {
            var result = started.execInContainer("sh", "-c",
                    "echo 's3.bucket.create -name " + BUCKET + "' | weed shell -master=localhost:9333");
            if (result.getExitCode() != 0) {
                throw new IllegalStateException("Creation du compartiment impossible : " + result.getStderr());
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
        container = started;
        awaitWritable();
    }

    /** SeaweedFS repond avant d'avoir un volume pret : on attend une premiere ecriture reussie. */
    private static void awaitWritable() {
        long deadline = System.nanoTime() + Duration.ofSeconds(60).toNanos();
        try (S3Client client = client(ACCESS_KEY, SECRET_KEY)) {
            while (true) {
                try {
                    client.putObject(b -> b.bucket(BUCKET).key("agencies/ready-probe"), RequestBody.fromBytes(new byte[0]));
                    client.deleteObject(b -> b.bucket(BUCKET).key("agencies/ready-probe"));
                    return;
                } catch (RuntimeException e) {
                    if (System.nanoTime() > deadline) {
                        throw new IllegalStateException("SeaweedFS n'accepte pas d'ecriture", e);
                    }
                    try {
                        Thread.sleep(500);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException(ie);
                    }
                }
            }
        }
    }
}
