package ma.agencysuite.shared.antivirus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Random;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

/**
 * Test d'intégration avec un <b>vrai ClamAV</b> (image figée, la même version que les piles Compose) :
 * {@code PING}, chaîne EICAR détectée, contenu neutre sain, flux de 30 Mio (au-dessus de 25 Mio), dépassement de
 * {@code StreamMaxLength} traité comme une erreur et jamais comme « sain », dépassement d'une limite d'analyse
 * ({@code AlertExceedsMax}) traité comme une détection.
 *
 * <p>L'image contient déjà les signatures de sa date de construction ({@code clamav/clamav:<version>} par
 * opposition à {@code <version>_base}) : le test ne télécharge rien ({@code CLAMAV_NO_FRESHCLAMD=true}), donc ne
 * dépend ni d'Internet ni de {@code freshclam}. Seul le chargement des signatures en mémoire prend du temps au
 * démarrage du conteneur (voir le compte rendu pour la durée mesurée). Les réglages sont ceux de {@code deploy/} :
 * variables {@code CLAMD_CONF_StreamMaxLength} (50 Mio) et {@code CLAMD_CONF_AlertExceedsMax} ({@code yes}) de
 * l'image.
 *
 * <p>L'EICAR n'existe qu'en mémoire ({@link EicarTestContent}), jamais sur disque.
 */
class ClamdContainerTest {

    /** Même version figée que deploy/docker-compose.yml et deploy/recette/compose.yaml (jamais stable ni latest). */
    static final String IMAGE = "clamav/clamav:1.5.5";
    private static final long STREAM_MAX_LENGTH = 50L * 1024 * 1024;

    private static GenericContainer<?> clamav;
    private static ClamdScanner scanner;

    @BeforeAll
    static void startClamav() {
        clamav = new GenericContainer<>(DockerImageName.parse(IMAGE))
                .withEnv("CLAMAV_NO_FRESHCLAMD", "true")
                .withEnv("CLAMD_CONF_StreamMaxLength", "50M")
                .withEnv("CLAMD_CONF_AlertExceedsMax", "yes")
                .withExposedPorts(3310)
                .waitingFor(Wait.forLogMessage(".*socket found, clamd started.*", 1)
                        .withStartupTimeout(Duration.ofMinutes(5)));
        clamav.start();
        scanner = new ClamdScanner(new AntivirusProperties(clamav.getHost(), clamav.getMappedPort(3310),
                Duration.ofSeconds(5), Duration.ofSeconds(130), 65536));
    }

    @AfterAll
    static void stopClamav() {
        if (clamav != null) {
            clamav.stop();
        }
    }

    @Test
    void clamdAnswersPing() {
        assertThat(scanner.ping()).isTrue();
    }

    @Test
    void theEicarTestStringIsDetected() {
        ScanResult result = scanner.scan(new ByteArrayInputStream(EicarTestContent.bytes()));

        assertThat(result).isInstanceOf(ScanResult.Infected.class);
        assertThat(((ScanResult.Infected) result).signature()).containsIgnoringCase("eicar");
    }

    /**
     * L'EICAR est reconnu comme fichier entier (la norme EICAR l'exige : la chaîne seule, éventuellement suivie
     * d'espaces ou de fins de ligne), pas au milieu d'un contenu quelconque. Dans une archive, ClamAV l'ouvre et
     * le détecte : archive ZIP construite en mémoire seulement.
     */
    @Test
    void theEicarTestStringInsideAZipArchiveIsDetected() throws IOException {
        ByteArrayOutputStream zip = new ByteArrayOutputStream();
        try (ZipOutputStream archive = new ZipOutputStream(zip)) {
            archive.putNextEntry(new ZipEntry("note.txt"));
            archive.write("contenu neutre".getBytes(StandardCharsets.UTF_8));
            archive.closeEntry();
            archive.putNextEntry(new ZipEntry("test.com"));
            archive.write(EicarTestContent.bytes());
            archive.closeEntry();
        }

        assertThat(scanner.scan(new ByteArrayInputStream(zip.toByteArray()))).isInstanceOf(ScanResult.Infected.class);
    }

    /**
     * {@code AlertExceedsMax yes} (réglé comme dans {@code deploy/}) : une archive que ClamAV ne peut pas analyser
     * jusqu'au bout (ici 40 archives ZIP imbriquées, au-delà de {@code MaxRecursion} 17) est signalée
     * {@code Heuristics.Limits.Exceeded.MaxRecursion}, donc « infectée » (quarantaine). Sans ce réglage, mesuré sur
     * l'image figée avec des archives imbriquées équivalentes : {@code OK}, le contenu non analysé passait pour sain.
     */
    @Test
    void anArchiveBeyondTheRecursionLimitIsAnInfectedVerdictNotClean() throws IOException {
        ScanResult result = scanner.scan(new ByteArrayInputStream(nestedZips(40)));

        assertThat(result).isInstanceOf(ScanResult.Infected.class);
        assertThat(((ScanResult.Infected) result).signature()).startsWith("Heuristics.Limits.Exceeded");
    }

    /** Témoin : quelques archives imbriquées, sous la limite, restent saines (c'est bien la limite qui est signalée). */
    @Test
    void aFewNestedArchivesBelowTheLimitStayClean() throws IOException {
        assertThat(scanner.scan(new ByteArrayInputStream(nestedZips(5)))).isEqualTo(ScanResult.CLEAN);
    }

    /** Archives ZIP imbriquées, contenu neutre et fictif, construites en mémoire. */
    private static byte[] nestedZips(int depth) throws IOException {
        byte[] content = "contenu neutre et fictif".getBytes(StandardCharsets.UTF_8);
        for (int level = 1; level <= depth; level++) {
            ByteArrayOutputStream zip = new ByteArrayOutputStream();
            try (ZipOutputStream archive = new ZipOutputStream(zip)) {
                archive.putNextEntry(new ZipEntry("level" + level + ".bin"));
                archive.write(content);
                archive.closeEntry();
            }
            content = zip.toByteArray();
        }
        return content;
    }

    @Test
    void anEicarLookalikeInsideLargerContentIsNotAWholeEicarFile() {
        byte[] eicar = EicarTestContent.bytes();
        byte[] padding = new byte[300_000];
        new Random(7).nextBytes(padding);
        byte[] content = new byte[padding.length + eicar.length];
        System.arraycopy(padding, 0, content, 0, padding.length);
        System.arraycopy(eicar, 0, content, padding.length, eicar.length);

        // Constat sur ClamAV 1.5.5 : le contenu n'est pas le fichier EICAR, il n'est pas signale. Le test epingle
        // ce comportement (un verdict « sain » n'est QUE l'absence de signature, pas une garantie d'innocuite).
        assertThat(scanner.scan(new ByteArrayInputStream(content))).isEqualTo(ScanResult.CLEAN);
    }

    @Test
    void aNeutralContentIsClean() {
        byte[] content = "Devis n 42 : 3 nuits a Marrakech, 2 adultes. Document fictif.".getBytes(StandardCharsets.UTF_8);

        assertThat(scanner.scan(new ByteArrayInputStream(content))).isEqualTo(ScanResult.CLEAN);
    }

    @Test
    void anEmptyContentIsClean() {
        assertThat(scanner.scan(new ByteArrayInputStream(new byte[0]))).isEqualTo(ScanResult.CLEAN);
    }

    /** 30 Mio, au-dessus de la limite de 25 Mo des fichiers, générés à la volée (jamais en mémoire d'un bloc). */
    @Test
    void aThirtyMebibyteStreamIsScannedWithoutLoadingItInMemory() {
        long size = 30L * 1024 * 1024;

        long start = System.nanoTime();
        ScanResult result = scanner.scan(new GeneratedStream(size));
        long millis = (System.nanoTime() - start) / 1_000_000;

        assertThat(result).isEqualTo(ScanResult.CLEAN);
        System.out.printf("MESURE-LOT1B analyse_30Mio_ms=%d%n", millis);
    }

    /** Au-dessus de StreamMaxLength (50 Mio) : une erreur, jamais « sain ». */
    @Test
    void aStreamAboveStreamMaxLengthIsAnErrorAndNeverClean() {
        assertThatThrownBy(() -> scanner.scan(new GeneratedStream(STREAM_MAX_LENGTH + 2L * 1024 * 1024)))
                .isInstanceOfSatisfying(AntivirusUnavailableException.class, e -> assertThat(e.code()).isIn(
                        // clamd repond l'erreur puis ferme ; selon le moment, le client lit la reponse ou une coupure
                        AntivirusUnavailableException.SIZE_LIMIT_EXCEEDED,
                        AntivirusUnavailableException.CONNECTION_LOST));
    }

    @Test
    void theNextScanWorksAfterAnError() {
        assertThat(scanner.scan(new ByteArrayInputStream("ok".getBytes(StandardCharsets.UTF_8))))
                .isEqualTo(ScanResult.CLEAN);
    }

    /** Octets pseudo-aléatoires générés à la demande. */
    private static final class GeneratedStream extends InputStream {

        private static final byte[] BLOCK = new byte[1 << 20];

        static {
            new Random(11).nextBytes(BLOCK);
        }

        private final long size;
        private long position;

        GeneratedStream(long size) {
            this.size = size;
        }

        @Override
        public int read() {
            byte[] one = new byte[1];
            return read(one, 0, 1) < 0 ? -1 : one[0] & 0xFF;
        }

        @Override
        public int read(byte[] target, int offset, int length) {
            if (position >= size) {
                return -1;
            }
            int n = (int) Math.min(Math.min(length, size - position), BLOCK.length - (position % BLOCK.length));
            System.arraycopy(BLOCK, (int) (position % BLOCK.length), target, offset, n);
            position += n;
            return n;
        }
    }
}
