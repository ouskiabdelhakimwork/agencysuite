package ma.agencysuite.shared.antivirus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import ma.agencysuite.shared.antivirus.FakeClamdServer.Behavior;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * Client clamd contre un faux serveur qui suit le protocole INSTREAM (étape 6, lot 1b, 2.2) : verdicts, erreurs,
 * dépassement de taille, coupures, réponses inconnues, délais, morceaux reçus (taille, ordre des octets de
 * longueur, fin du flux). Fermé par défaut : aucune de ces situations ne doit jamais donner « sain » sauf la
 * réponse exacte {@code stream: OK}.
 */
@ExtendWith(OutputCaptureExtension.class)
class ClamdScannerTest {

    private FakeClamdServer clamd;

    @BeforeEach
    void startFakeClamd() throws IOException {
        clamd = new FakeClamdServer();
    }

    @AfterEach
    void stopFakeClamd() throws IOException {
        clamd.close();
    }

    private ClamdScanner scanner() {
        return scanner(Duration.ofSeconds(5));
    }

    private ClamdScanner scanner(Duration readTimeout) {
        return new ClamdScanner(new AntivirusProperties("127.0.0.1", clamd.port(), Duration.ofSeconds(2), readTimeout,
                65536));
    }

    private static byte[] randomBytes(int length) {
        byte[] bytes = new byte[length];
        new Random(42).nextBytes(bytes);
        return bytes;
    }

    // ---- verdicts

    @Test
    void cleanContentIsSentInChunksAndEndsWithAnEmptyChunk() throws Exception {
        byte[] content = randomBytes(200_000);

        ScanResult result = scanner().scan(new ByteArrayInputStream(content));

        assertThat(result).isEqualTo(ScanResult.CLEAN).isInstanceOf(ScanResult.Clean.class);
        FakeClamdServer.Session session = clamd.onlySession();
        assertThat(session.command).isEqualTo("zINSTREAM");
        // 200 000 = 3 x 65 536 + 3 392 : morceaux de 64 Kio, le dernier plus court
        assertThat(session.chunkSizes).containsExactly(65_536, 65_536, 65_536, 3_392);
        // Longueur sur 4 octets, gros-boutiste (65 536 = 0x00010000)
        assertThat(session.firstLengthBytes).containsExactly(0x00, 0x01, 0x00, 0x00);
        assertThat(session.endOfStreamReceived).as("morceau vide de fin recu").isTrue();
        assertThat(session.content()).isEqualTo(content);
    }

    @Test
    void anEmptyContentSendsOnlyTheEndOfStream() throws Exception {
        ScanResult result = scanner().scan(new ByteArrayInputStream(new byte[0]));

        assertThat(result).isEqualTo(ScanResult.CLEAN);
        FakeClamdServer.Session session = clamd.onlySession();
        assertThat(session.chunkSizes).isEmpty();
        assertThat(session.endOfStreamReceived).isTrue();
    }

    @Test
    void anExactMultipleOfTheChunkSizeDoesNotSendAnEmptyChunkBeforeTheEnd() throws Exception {
        // Un morceau vide termine le flux : il ne doit jamais etre envoye au milieu
        byte[] content = randomBytes(2 * 65_536);

        scanner().scan(new ByteArrayInputStream(content));

        FakeClamdServer.Session session = clamd.onlySession();
        assertThat(session.chunkSizes).containsExactly(65_536, 65_536);
        assertThat(session.content()).isEqualTo(content);
        assertThat(session.endOfStreamReceived).isTrue();
    }

    @Test
    void aSlowSourceDeliveringSmallPiecesIsStillSentAsFullChunks() throws Exception {
        byte[] content = randomBytes(150_000);
        InputStream trickle = new InputStream() {
            private int position;

            @Override
            public int read() {
                return position < content.length ? content[position++] & 0xFF : -1;
            }

            @Override
            public int read(byte[] target, int offset, int length) {
                if (position >= content.length) {
                    return -1;
                }
                int n = Math.min(Math.min(length, 1000), content.length - position);
                System.arraycopy(content, position, target, offset, n);
                position += n;
                return n;
            }
        };

        scanner().scan(trickle);

        FakeClamdServer.Session session = clamd.onlySession();
        assertThat(session.chunkSizes).containsExactly(65_536, 65_536, 18_928);
        assertThat(session.content()).isEqualTo(content);
    }

    @Test
    void anInfectedContentGivesTheSignatureName() {
        clamd.behaving(new Behavior.Found("Eicar-Signature"));

        ScanResult result = scanner().scan(new ByteArrayInputStream(new byte[] {1, 2, 3}));

        assertThat(result).isEqualTo(new ScanResult.Infected("Eicar-Signature"));
        assertThat(result.isClean()).isFalse();
    }

    /**
     * {@code AlertExceedsMax yes} (deploy/) : quand un fichier dépasse une limite de ClamAV (taille, taille cumulée
     * décompressée, imbrication), clamd répond {@code Heuristics.Limits.Exceeded.<limite> FOUND}. C'est un verdict
     * « infecté » comme un autre (quarantaine), ni « sain » ni une erreur d'indisponibilité.
     */
    @ParameterizedTest
    @ValueSource(strings = {"Heuristics.Limits.Exceeded", "Heuristics.Limits.Exceeded.MaxFileSize",
            "Heuristics.Limits.Exceeded.MaxScanSize", "Heuristics.Limits.Exceeded.MaxRecursion"})
    void aLimitsExceededDetectionIsAnInfectedVerdict(String signature) {
        clamd.behaving(new Behavior.Found(signature));

        ScanResult result = scanner().scan(new ByteArrayInputStream(new byte[] {1, 2, 3}));

        assertThat(result).isEqualTo(new ScanResult.Infected(signature));
        assertThat(result.isClean()).isFalse();
    }

    @Test
    void theSignatureNameIsCleanedOfControlCharactersAndBounded() {
        clamd.behaving(new Behavior.Found("Win.Test\u0001.Sig\u001b[31m-" + "x".repeat(500)));

        ScanResult result = scanner().scan(new ByteArrayInputStream(new byte[] {1}));

        String signature = ((ScanResult.Infected) result).signature();
        assertThat(signature).startsWith("Win.Test.Sig[31m-").hasSizeLessThanOrEqualTo(200);
        assertThat(signature).doesNotContainPattern("[\\x00-\\x1f\\x7f]");
    }

    @Test
    void aFoundReplyWithoutAnyNameIsAProtocolError() {
        clamd.behaving(new Behavior.Raw("stream:  FOUND", true));

        assertThatThrownBy(() -> scanner().scan(new ByteArrayInputStream(new byte[] {1})))
                .isInstanceOfSatisfying(AntivirusUnavailableException.class,
                        e -> assertThat(e.code()).isEqualTo(AntivirusUnavailableException.PROTOCOL_ERROR));
    }

    // ---- erreurs : jamais « sain »

    @Test
    void anErrorReplyIsNeverClean() {
        clamd.behaving(new Behavior.Error("Some internal problem"));

        assertThatThrownBy(() -> scanner().scan(new ByteArrayInputStream(new byte[] {1})))
                .isInstanceOfSatisfying(AntivirusUnavailableException.class, e -> {
                    assertThat(e.code()).isEqualTo(AntivirusUnavailableException.SCAN_ERROR);
                    // ni le message de clamd ni le contenu ne remontent dans l'exception
                    assertThat(e.getMessage()).doesNotContain("internal problem");
                });
    }

    @Test
    void exceedingStreamMaxLengthIsAnErrorNeverClean() {
        clamd.behaving(new Behavior.SizeLimit(100_000));

        assertThatThrownBy(() -> scanner().scan(new ByteArrayInputStream(randomBytes(1_000_000))))
                .isInstanceOfSatisfying(AntivirusUnavailableException.class,
                        e -> assertThat(e.code()).isEqualTo(AntivirusUnavailableException.SIZE_LIMIT_EXCEEDED));
    }

    @Test
    void aContentJustUnderTheLimitIsAccepted() {
        clamd.behaving(new Behavior.SizeLimit(100_000));

        assertThat(scanner().scan(new ByteArrayInputStream(randomBytes(100_000)))).isEqualTo(ScanResult.CLEAN);
    }

    @Test
    void aConnectionCutInTheMiddleIsAnError() {
        clamd.behaving(new Behavior.CutMidway(70_000));

        assertThatThrownBy(() -> scanner().scan(new ByteArrayInputStream(randomBytes(5_000_000))))
                .isInstanceOfSatisfying(AntivirusUnavailableException.class,
                        e -> assertThat(e.code()).isEqualTo(AntivirusUnavailableException.CONNECTION_LOST));
    }

    @Test
    void aConnectionClosedWithoutReplyIsAnError() {
        clamd.behaving(new Behavior.CutBeforeReply());

        assertThatThrownBy(() -> scanner().scan(new ByteArrayInputStream(randomBytes(1000))))
                .isInstanceOfSatisfying(AntivirusUnavailableException.class,
                        e -> assertThat(e.code()).isEqualTo(AntivirusUnavailableException.CONNECTION_LOST));
    }

    @ParameterizedTest
    @ValueSource(strings = {"OK", "stream: ok", "stream: OK extra", "stream:OK", "stream OK", "PONG",
            "UNKNOWN COMMAND", "garbage", "stream: Eicar FOUNDX", "FOUND", "stream: x"})
    void anyUnexpectedReplyIsAProtocolErrorNeverClean(String reply) {
        clamd.behaving(new Behavior.Raw(reply, true));

        assertThatThrownBy(() -> scanner().scan(new ByteArrayInputStream(new byte[] {1})))
                .isInstanceOfSatisfying(AntivirusUnavailableException.class,
                        e -> assertThat(e.code()).isEqualTo(AntivirusUnavailableException.PROTOCOL_ERROR));
    }

    @Test
    void anEmptyReplyIsAProtocolError() {
        clamd.behaving(new Behavior.Raw("", true));

        assertThatThrownBy(() -> scanner().scan(new ByteArrayInputStream(new byte[] {1})))
                .isInstanceOfSatisfying(AntivirusUnavailableException.class,
                        e -> assertThat(e.code()).isEqualTo(AntivirusUnavailableException.PROTOCOL_ERROR));
    }

    @Test
    void aReplyWithoutItsTerminatorIsNotAVerdict() {
        // « stream: OK » coupe avant le \0 : la connexion se ferme, ce n'est pas un verdict
        clamd.behaving(new Behavior.Raw("stream: OK", false));

        assertThatThrownBy(() -> scanner().scan(new ByteArrayInputStream(new byte[] {1})))
                .isInstanceOfSatisfying(AntivirusUnavailableException.class,
                        e -> assertThat(e.code()).isEqualTo(AntivirusUnavailableException.PROTOCOL_ERROR));
    }

    @Test
    void anEndlessReplyIsRefused() {
        clamd.behaving(new Behavior.Raw("x".repeat(10_000), true));

        assertThatThrownBy(() -> scanner().scan(new ByteArrayInputStream(new byte[] {1})))
                .isInstanceOfSatisfying(AntivirusUnavailableException.class,
                        e -> assertThat(e.code()).isEqualTo(AntivirusUnavailableException.PROTOCOL_ERROR));
    }

    // ---- delais et joignabilite

    @Test
    void aServerThatNeverAnswersTimesOut() {
        clamd.behaving(new Behavior.Silent());

        long start = System.nanoTime();
        assertThatThrownBy(() -> scanner(Duration.ofMillis(400)).scan(new ByteArrayInputStream(new byte[] {1})))
                .isInstanceOfSatisfying(AntivirusUnavailableException.class,
                        e -> assertThat(e.code()).isEqualTo(AntivirusUnavailableException.TIMEOUT));
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(5));
    }

    @Test
    void anUnreachableServerIsAnError() throws IOException {
        int closedPort;
        try (ServerSocket probe = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            closedPort = probe.getLocalPort();
        }
        ClamdScanner unreachable = new ClamdScanner(new AntivirusProperties("127.0.0.1", closedPort,
                Duration.ofSeconds(1), Duration.ofSeconds(1), 65536));

        assertThatThrownBy(() -> unreachable.scan(new ByteArrayInputStream(new byte[] {1})))
                .isInstanceOfSatisfying(AntivirusUnavailableException.class,
                        e -> assertThat(e.code()).isEqualTo(AntivirusUnavailableException.CONNECT_FAILED));
    }

    // ---- lecture du contenu

    @Test
    void aFailingSourceNeverSendsTheEndOfStreamSoATruncatedContentIsNeverDeclaredClean() throws Exception {
        byte[] head = randomBytes(100_000);
        InputStream failing = new InputStream() {
            private int position;

            @Override
            public int read() throws IOException {
                throw new IOException("source en panne");
            }

            @Override
            public int read(byte[] target, int offset, int length) throws IOException {
                if (position >= head.length) {
                    throw new IOException("source en panne");
                }
                int n = Math.min(length, head.length - position);
                System.arraycopy(head, position, target, offset, n);
                position += n;
                return n;
            }
        };

        assertThatThrownBy(() -> scanner().scan(failing)).isInstanceOf(UncheckedIOException.class);

        FakeClamdServer.Session session = clamd.onlySession();
        assertThat(session.endOfStreamReceived).as("la fin du flux n'a PAS ete envoyee").isFalse();
    }

    // ---- PING

    @Test
    void pingAnswersTrueOnlyForPong() {
        assertThat(scanner().ping()).isTrue();
    }

    @Test
    void pingIsFalseOnAnyOtherAnswerOrNoAnswer() {
        clamd.pingBehaving(new Behavior.Raw("PANG", true));
        assertThat(scanner().ping()).isFalse();

        clamd.pingBehaving(new Behavior.Raw("PONG", false));          // pas de terminateur : pas de reponse complete
        assertThat(scanner().ping()).isFalse();

        clamd.pingBehaving(new Behavior.Raw("", true));
        assertThat(scanner().ping()).isFalse();

        clamd.pingBehaving(new Behavior.Silent());
        assertThat(scanner(Duration.ofMillis(300)).ping()).isFalse();
    }

    @Test
    void pingIsFalseWhenNothingListensAndNeverThrows() throws IOException {
        int closedPort;
        try (ServerSocket probe = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            closedPort = probe.getLocalPort();
        }

        assertThat(new ClamdScanner(new AntivirusProperties("127.0.0.1", closedPort, Duration.ofSeconds(1),
                Duration.ofSeconds(1), 65536)).ping()).isFalse();
    }

    // ---- journaux et configuration

    @Test
    void logsTheVerdictAndTheSignatureButNeverTheContent(CapturedOutput output) {
        clamd.behaving(new Behavior.Found("Eicar-Signature"));
        byte[] content = "CONTENU-CONFIDENTIEL-A-NE-JAMAIS-JOURNALISER".getBytes(StandardCharsets.UTF_8);

        scanner().scan(new ByteArrayInputStream(content));

        assertThat(output.getAll()).contains("Eicar-Signature").doesNotContain("CONTENU-CONFIDENTIEL");
    }

    @Test
    void propertiesRefuseInvalidValues() {
        Duration five = Duration.ofSeconds(5);
        List<Runnable> invalid = List.of(
                () -> new AntivirusProperties(" ", 3310, five, five, 65536),
                () -> new AntivirusProperties("clamav", 0, five, five, 65536),
                () -> new AntivirusProperties("clamav", 70_000, five, five, 65536),
                () -> new AntivirusProperties("clamav", 3310, Duration.ZERO, five, 65536),
                () -> new AntivirusProperties("clamav", 3310, five, Duration.ofSeconds(-1), 65536),
                () -> new AntivirusProperties("clamav", 3310, five, five, 10));
        for (Runnable create : invalid) {
            assertThatThrownBy(create::run).isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(Arrays.asList(new AntivirusProperties("clamav", 3310, five, five, 65536).host())).containsExactly("clamav");
    }
}
