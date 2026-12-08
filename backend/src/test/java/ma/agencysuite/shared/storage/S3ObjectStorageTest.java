package ma.agencysuite.shared.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.UUID;
import ma.agencysuite.SeaweedFs;
import ma.agencysuite.shared.tenant.AgencyId;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Stockage S3 sur un SeaweedFS reel avec identite (Testcontainers, meme image figee que les piles) :
 * ecrire, lire, supprimer, objet absent, cles refusees, gros flux, acces anonyme et mauvaise cle refuses.
 */
class S3ObjectStorageTest {

    private static final AgencyId AGENCY = new AgencyId(UUID.randomUUID());

    private static S3ObjectStorage storage;

    @BeforeAll
    static void connect() {
        storage = (S3ObjectStorage) StorageTestAccess.s3(SeaweedFs.ACCESS_KEY, SeaweedFs.SECRET_KEY);
    }

    @AfterAll
    static void close() {
        storage.close();
    }

    @Test
    void writesReadsAndDeletesAnObject() throws IOException {
        String key = ObjectKeys.agencyKey(AGENCY, "round-trip/" + UUID.randomUUID());
        byte[] content = "contenu de test".getBytes(StandardCharsets.UTF_8);

        assertThat(storage.exists(key)).isFalse();
        storage.put(key, new ByteArrayInputStream(content), content.length);

        assertThat(storage.exists(key)).isTrue();
        try (InputStream in = storage.get(key)) {
            assertThat(in.readAllBytes()).isEqualTo(content);
        }
        storage.delete(key);
        assertThat(storage.exists(key)).isFalse();
    }

    @Test
    void replacesAnExistingObject() throws IOException {
        String key = ObjectKeys.brandingKey(AGENCY, "logo-" + UUID.randomUUID());
        storage.put(key, new ByteArrayInputStream(new byte[] {1, 2, 3}), 3);
        storage.put(key, new ByteArrayInputStream(new byte[] {9}), 1);

        try (InputStream in = storage.get(key)) {
            assertThat(in.readAllBytes()).containsExactly(9);
        }
        storage.delete(key);
    }

    @Test
    void storesAnEmptyObject() throws IOException {
        String key = ObjectKeys.agencyKey(AGENCY, "empty-" + UUID.randomUUID());
        storage.put(key, new ByteArrayInputStream(new byte[0]), 0);

        assertThat(storage.exists(key)).isTrue();
        try (InputStream in = storage.get(key)) {
            assertThat(in.readAllBytes()).isEmpty();
        }
        storage.delete(key);
    }

    /**
     * Les cles que genere deploy/README.md (octets aleatoires en Base64) fonctionnent de bout en bout : cle
     * d'acces en Base64 « URL », cle secrete en Base64 standard avec +, / et =. Une cle d'acces avec un
     * slash est illisible pour SigV4 (constate : 400).
     */
    @Test
    void keysInTheDocumentedBase64FormatWork() throws IOException {
        try (S3ObjectStorage base64 = (S3ObjectStorage) StorageTestAccess.s3(SeaweedFs.BASE64_ACCESS_KEY,
                SeaweedFs.BASE64_SECRET_KEY)) {
            String key = ObjectKeys.agencyKey(AGENCY, "base64-keys-" + UUID.randomUUID());
            byte[] content = "cles Base64".getBytes(StandardCharsets.UTF_8);

            base64.verifyBucket();
            base64.put(key, new ByteArrayInputStream(content), content.length);
            try (InputStream in = base64.get(key)) {
                assertThat(in.readAllBytes()).isEqualTo(content);
            }
            base64.delete(key);
            assertThat(base64.exists(key)).isFalse();
        }
    }

    @Test
    void anAbsentObjectIsReportedAsSuch() {
        String key = ObjectKeys.agencyKey(AGENCY, "absent-" + UUID.randomUUID());

        assertThat(storage.exists(key)).isFalse();
        assertThatThrownBy(() -> storage.get(key)).isInstanceOf(ObjectNotFoundException.class);
        // Supprimer un objet absent n'est pas une erreur
        storage.delete(key);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "/agencies/x", "agencies/../x", "other/x", "agencies/not-an-agency/x",
            "agencies/0192f3c4-0000-7000-8000-000000000001/a\u0000b"})
    void everyOperationRefusesAnInvalidKey(String key) {
        ByteArrayInputStream content = new ByteArrayInputStream(new byte[1]);

        assertThatThrownBy(() -> storage.put(key, content, 1)).isInstanceOf(InvalidObjectKeyException.class);
        assertThatThrownBy(() -> storage.get(key)).isInstanceOf(InvalidObjectKeyException.class);
        assertThatThrownBy(() -> storage.delete(key)).isInstanceOf(InvalidObjectKeyException.class);
        assertThatThrownBy(() -> storage.exists(key)).isInstanceOf(InvalidObjectKeyException.class);
    }

    /**
     * Un flux de 30 Mio traverse le stockage sans etre materialise : l'entree est generee a la volee et la
     * sortie est seulement condensee (SHA-256), aucun tableau de la taille du contenu n'est cree.
     */
    @Test
    void streamsALargeObjectWithoutLoadingItInMemory() throws Exception {
        long size = 30L * 1024 * 1024;
        String key = ObjectKeys.agencyKey(AGENCY, "large-" + UUID.randomUUID());
        MessageDigest written = MessageDigest.getInstance("SHA-256");

        storage.put(key, new GeneratedInputStream(size, written), size);

        MessageDigest read = MessageDigest.getInstance("SHA-256");
        long total = 0;
        try (InputStream in = storage.get(key)) {
            byte[] buffer = new byte[64 * 1024];
            int n;
            while ((n = in.read(buffer)) > 0) {
                read.update(buffer, 0, n);
                total += n;
            }
        }
        assertThat(total).isEqualTo(size);
        assertThat(HexFormat.of().formatHex(read.digest())).isEqualTo(HexFormat.of().formatHex(written.digest()));
        storage.delete(key);
    }

    @Test
    void aWrongAccessKeyIsRefusedWithoutLeakingAnySecret() {
        try (S3ObjectStorage unauthorized = (S3ObjectStorage) StorageTestAccess.s3("wrong-access-key",
                "wrong-secret-key-0123456789")) {
            String key = ObjectKeys.agencyKey(AGENCY, "denied-" + UUID.randomUUID());

            assertThatThrownBy(() -> unauthorized.put(key, new ByteArrayInputStream(new byte[1]), 1))
                    .isInstanceOf(StorageException.class)
                    .satisfies(e -> assertThat(messages(e))
                            .doesNotContain("wrong-access-key", "wrong-secret-key-0123456789", key)
                            .contains("403"));
        }
    }

    /**
     * Un envoi dont le flux echoue n'est pas rejoue par le SDK (un flux ne se relit pas) : l'erreur reelle
     * ressort en StorageException, et rien n'est enregistre.
     */
    @Test
    void aFailingUploadStreamSurfacesAsAStorageExceptionAndStoresNothing() {
        String key = ObjectKeys.agencyKey(AGENCY, "broken-" + UUID.randomUUID());
        InputStream broken = new InputStream() {
            @Override
            public int read() throws IOException {
                throw new IOException("lecture impossible");
            }
        };

        assertThatThrownBy(() -> storage.put(key, broken, 100)).isInstanceOf(StorageException.class);
        assertThat(storage.exists(key)).isFalse();
    }

    @Test
    void anonymousAccessIsRefused() throws Exception {
        HttpClient http = HttpClient.newHttpClient();
        String object = SeaweedFs.endpoint() + "/" + SeaweedFs.BUCKET + "/agencies/anonymous-probe";

        HttpResponse<String> get = http.send(HttpRequest.newBuilder(URI.create(object)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        HttpResponse<String> put = http.send(HttpRequest.newBuilder(URI.create(object))
                .PUT(HttpRequest.BodyPublishers.ofString("anonyme")).build(), HttpResponse.BodyHandlers.ofString());
        HttpResponse<String> list = http.send(HttpRequest.newBuilder(
                URI.create(SeaweedFs.endpoint() + "/" + SeaweedFs.BUCKET + "/")).GET().build(),
                HttpResponse.BodyHandlers.ofString());

        assertThat(get.statusCode()).isEqualTo(403);
        assertThat(put.statusCode()).isEqualTo(403);
        assertThat(list.statusCode()).isEqualTo(403);
        // Et rien n'a ete ecrit par la requete anonyme
        assertThat(storage.exists("agencies/" + UUID.randomUUID() + "/never-written")).isFalse();
    }

    @Test
    void theApplicationIdentityCannotTouchAnotherBucket() {
        try (S3ObjectStorage other = (S3ObjectStorage) StorageTestAccess.s3("another-bucket", SeaweedFs.ACCESS_KEY,
                SeaweedFs.SECRET_KEY)) {
            assertThatThrownBy(() -> other.put(ObjectKeys.agencyKey(AGENCY, "x"),
                    new ByteArrayInputStream(new byte[1]), 1)).isInstanceOf(StorageException.class)
                    .hasMessageContaining("403");
        }
    }

    @Test
    void verifyBucketPassesForTheExistingBucketAndFailsClearlyForAMissingOne() {
        storage.verifyBucket();

        try (S3ObjectStorage missing = (S3ObjectStorage) StorageTestAccess.s3("bucket-that-does-not-exist",
                SeaweedFs.ACCESS_KEY, SeaweedFs.SECRET_KEY)) {
            assertThatThrownBy(missing::verifyBucket)
                    .isInstanceOf(StorageException.class)
                    .hasMessageContaining("bucket-that-does-not-exist")
                    .satisfies(e -> assertThat(messages(e)).doesNotContain(SeaweedFs.ACCESS_KEY, SeaweedFs.SECRET_KEY));
        }
    }

    private static String messages(Throwable error) {
        StringBuilder all = new StringBuilder();
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            all.append(cause.getMessage()).append('\n');
        }
        return all.toString();
    }

    /** Octets deterministes generes a la demande, condenses au fil de la lecture. */
    private static final class GeneratedInputStream extends InputStream {

        private final long size;
        private final MessageDigest digest;
        private long position;

        GeneratedInputStream(long size, MessageDigest digest) {
            this.size = size;
            this.digest = digest;
        }

        @Override
        public int read() {
            if (position >= size) {
                return -1;
            }
            byte value = (byte) (position * 31 + (position >>> 8));
            position++;
            digest.update(value);
            return value & 0xFF;
        }

        @Override
        public int read(byte[] target, int offset, int length) {
            if (position >= size) {
                return -1;
            }
            int n = (int) Math.min(length, size - position);
            for (int i = 0; i < n; i++) {
                target[offset + i] = (byte) ((position + i) * 31 + ((position + i) >>> 8));
            }
            digest.update(target, offset, n);
            position += n;
            return n;
        }
    }

}
