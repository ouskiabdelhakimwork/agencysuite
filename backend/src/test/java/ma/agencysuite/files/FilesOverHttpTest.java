package ma.agencysuite.files;

import static ma.agencysuite.TestTokens.agency;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jayway.jsonpath.JsonPath;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;
import ma.agencysuite.SeaweedFsTestConfiguration;
import ma.agencysuite.TestcontainersConfiguration;
import ma.agencysuite.crm.CrmApi;
import ma.agencysuite.platform.PlatformTestData;
import ma.agencysuite.shared.storage.ObjectStorage;
import ma.agencysuite.shared.tasks.TaskRunnerAccess;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Le module Fichiers avec un <b>vrai serveur HTTP</b> (Tomcat sur un port libre, vrais jetons signes) : ce que MockMvc
 * ne peut pas montrer.
 * <ul>
 *   <li>un depot de 8 Mio ne cree <b>aucun fichier temporaire en clair</b> (surveillance du dossier temporaire de
 *       Tomcat et de {@code java.io.tmpdir}, avec un temoin multipart qui prouve que l'instrument voit un tel fichier) ;</li>
 *   <li>un contenu stocke <b>altere</b> coupe la connexion en cours de telechargement : le client voit une erreur, jamais
 *       un fichier tronque presente comme complet ;</li>
 *   <li>{@code Content-Length} absent (corps en morceaux) : 411 ; annonce trop grande : 413 ; annonce mensongere (plus
 *       que ce qui est envoye) : le depot echoue et ne laisse rien.</li>
 * </ul>
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, SeaweedFsTestConfiguration.class, FilesTestConfiguration.class,
        RealHttpTestConfiguration.class})
class FilesOverHttpTest {

    /**
     * Dossier de travail de CE test : le dossier de base de Tomcat ({@code server.tomcat.basedir}, donc son dossier
     * {@code work}) et l'emplacement des envois multipart ({@code spring.servlet.multipart.location}) y sont fixes, au
     * lieu du dossier temporaire du systeme (des milliers d'entrees, dossier de Tomcat au nom aleatoire). Le surveillant
     * parcourt ce petit dossier en continu : rien n'est devine.
     */
    private static final Path WORK = createWorkDirectory();

    private static Path createWorkDirectory() {
        try {
            Path work = Files.createTempDirectory("lot2a-http-");
            Files.createDirectories(work.resolve("tomcat"));
            Files.createDirectories(work.resolve("multipart"));
            return work;
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    @DynamicPropertySource
    static void workDirectories(DynamicPropertyRegistry registry) {
        registry.add("server.tomcat.basedir", () -> WORK.resolve("tomcat").toString());
        registry.add("spring.servlet.multipart.location", () -> WORK.resolve("multipart").toString());
    }

    @AfterAll
    static void deleteWorkDirectory() throws IOException {
        try (Stream<Path> tree = Files.walk(WORK)) {
            tree.sorted(java.util.Comparator.reverseOrder()).forEach(path -> path.toFile().delete());
        }
    }

    @LocalServerPort
    private int port;
    @Autowired
    private MockMvc mvc;
    @Autowired
    private PlatformTestData data;
    @Autowired
    private FilesTestData filesData;
    @Autowired
    private TaskRunnerAccess runner;
    @Autowired
    private ObjectStorage storage;

    private final String suffix = PlatformTestData.randomSuffix();
    private final HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
    private FilesApi api;
    private UUID agencyId;
    private UUID folder;

    @BeforeEach
    void createAgency() throws Exception {
        FakeClamd.clean();
        api = new FilesApi(mvc);
        agencyId = data.createAgency("fhttp-" + suffix);
        data.subscribe(agencyId, "STARTER");
        UUID customer = new CrmApi(mvc).createOk(agency(agencyId), CrmApi.individual("Client Http " + suffix));
        folder = api.folderId(agency(agencyId), "customer", customer, "MISC");
    }

    @AfterEach
    void cleanUp() {
        FakeClamd.clean();
        data.deleteAgenciesWithSuffix(suffix);
    }

    private URI uri(String path) {
        return URI.create("http://localhost:" + port + path);
    }

    private HttpRequest.Builder authorized(String path) {
        return HttpRequest.newBuilder(uri(path)).header("Authorization", RealHttpTestConfiguration.bearer(agencyId));
    }

    private HttpResponse<String> uploadOverHttp(String name, byte[] content) throws Exception {
        HttpRequest request = authorized("/api/v1/files/folders/" + folder + "/files")
                .header("Content-Type", "application/octet-stream")
                .header("X-File-Name", FilesApi.encodeName(name))
                .POST(BodyPublishers.ofByteArray(content)).build();
        return client.send(request, BodyHandlers.ofString());
    }

    // ---- parcours reel

    @Test
    void aFileUploadedOverHttpIsScannedAndDownloadedIdentically() throws Exception {
        byte[] content = FileSamples.pdf(2 * 1024 * 1024 + 17);

        HttpResponse<String> created = uploadOverHttp("reel.pdf", content);
        assertThat(created.statusCode()).isEqualTo(201);
        UUID id = UUID.fromString(JsonPath.read(created.body(), "$.id"));
        assertThat(created.headers().firstValue("Location")).contains("/api/v1/files/" + id);
        runner.runNow(100);

        HttpResponse<byte[]> downloaded = client.send(authorized("/api/v1/files/files/" + id + "/content").GET()
                .build(), BodyHandlers.ofByteArray());
        assertThat(downloaded.statusCode()).isEqualTo(200);
        assertThat(downloaded.body()).isEqualTo(content);
        assertThat(downloaded.headers().firstValue("Content-Length")).contains(String.valueOf(content.length));
        assertThat(downloaded.headers().firstValue("X-Content-Type-Options")).contains("nosniff");
        assertThat(downloaded.headers().firstValue("Content-Security-Policy")).contains("sandbox");
        assertThat(downloaded.headers().firstValue("Cache-Control")).contains("no-store");
    }

    // ---- aucun fichier temporaire en clair

    /**
     * Surveille le dossier de travail de ce test ({@link #WORK} : base de Tomcat et emplacement du multipart) en
     * continu, et les fichiers directement dans {@code java.io.tmpdir} : tout fichier ordinaire qui apparait et dont le
     * debut contient le marqueur est note. Le temoin multipart prouve que l'instrument voit un fichier temporaire
     * quand il en existe un.
     */
    private final class TempFileWatcher implements AutoCloseable {

        private final byte[] marker;
        private final Path tmp = Path.of(System.getProperty("java.io.tmpdir"));
        private final long startMillis = System.currentTimeMillis() - 2000;
        private final Set<Path> carryingMarker = ConcurrentHashMap.newKeySet();
        private final Set<Path> newFiles = ConcurrentHashMap.newKeySet();
        private final AtomicBoolean running = new AtomicBoolean(true);
        private final Thread tomcatThread;
        private final Thread tmpThread;

        TempFileWatcher(String marker) {
            this.marker = marker.getBytes(StandardCharsets.UTF_8);
            // Deux fils : le dossier de Tomcat est petit et surveille tres souvent ; java.io.tmpdir contient des
            // milliers d'entrees (un balayage dure longtemps) et ne doit pas retarder la surveillance de Tomcat
            this.tomcatThread = loop(this::scanTomcat, 1);
            this.tmpThread = loop(this::scanTmp, 0);
        }

        private Thread loop(Runnable scan, long pauseMillis) {
            return Thread.ofPlatform().daemon().start(() -> {
                while (running.get()) {
                    scan.run();
                    try {
                        Thread.sleep(pauseMillis);
                    } catch (InterruptedException e) {
                        return;
                    }
                }
            });
        }

        /** Dossier de travail de ce test (Tomcat et multipart n'ecrivent que la), parcouru en profondeur. */
        private void scanTomcat() {
            try (Stream<Path> files = Files.walk(WORK)) {
                files.filter(Files::isRegularFile).forEach(this::inspect);
            } catch (IOException | RuntimeException vanished) {
                // fichier supprime pendant le parcours : on ignore
            }
        }

        /** Fichiers ordinaires directement dans {@code java.io.tmpdir}. */
        private void scanTmp() {
            try (Stream<Path> files = Files.list(tmp)) {
                files.filter(Files::isRegularFile).forEach(this::inspect);
            } catch (IOException | RuntimeException ignored) {
                // le dossier temporaire change sans cesse
            }
        }

        private void inspect(Path file) {
            try {
                if (Files.getLastModifiedTime(file).toMillis() < startMillis) {
                    return;
                }
                newFiles.add(file);
                byte[] head = new byte[64 * 1024];
                try (var in = Files.newInputStream(file)) {
                    int read = in.readNBytes(head, 0, head.length);
                    if (indexOf(head, read, marker) >= 0) {
                        carryingMarker.add(file);
                    }
                }
            } catch (IOException | RuntimeException vanished) {
                // fichier disparu
            }
        }

        private static int indexOf(byte[] data, int length, byte[] pattern) {
            for (int i = 0; i + pattern.length <= length; i++) {
                int j = 0;
                while (j < pattern.length && data[i + j] == pattern[j]) {
                    j++;
                }
                if (j == pattern.length) {
                    return i;
                }
            }
            return -1;
        }

        Set<Path> filesCarryingTheMarker() {
            return carryingMarker;
        }

        /** Tous les fichiers recents vus (pour le message d'un echec : l'instrument voit-il quelque chose ?). */
        Set<Path> filesSeen() {
            return newFiles;
        }

        @Override
        public void close() {
            running.set(false);
            tomcatThread.interrupt();
            tmpThread.interrupt();
        }
    }

    private static byte[] contentWithMarker(String marker, int size) {
        return FileSamples.padded(FileSamples.concat(FileSamples.pdf(), FileSamples.ascii("\n%" + marker + "\n")),
                size);
    }

    @Test
    void anUploadOf8MiBCreatesNoClearTemporaryFile() throws Exception {
        String marker = "MARQUEUR-DEPOT-" + UUID.randomUUID();
        byte[] content = contentWithMarker(marker, 8 * 1024 * 1024);

        try (TempFileWatcher watcher = new TempFileWatcher(marker)) {
            Thread.sleep(50);
            HttpResponse<String> response = uploadOverHttp("gros.pdf", content);
            Thread.sleep(300);

            assertThat(response.statusCode()).isEqualTo(201);
            assertThat(watcher.filesCarryingTheMarker()).as("fichiers temporaires en clair pendant le depot").isEmpty();
        }
    }

    @Test
    void theWatcherSeesTheClearTemporaryFileOfAMultipartUpload() throws Exception {
        // Temoin : un contenu envoye en multipart laisse un fichier temporaire en clair que le surveillant doit voir.
        // 900 Kio : le multipart de Spring refuse de toute facon plus de 1 Mio par fichier (spring.servlet.multipart.
        // max-file-size, 1MB par defaut), autre raison de ne pas l'utiliser pour des fichiers de 25 Mio.
        String marker = "MARQUEUR-TEMOIN-" + UUID.randomUUID();
        byte[] content = contentWithMarker(marker, 900 * 1024);
        String boundary = "frontiere-" + UUID.randomUUID();
        byte[] body = FileSamples.concat(
                FileSamples.ascii("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; "
                        + "filename=\"t.bin\"\r\nContent-Type: application/octet-stream\r\n\r\n"),
                content, FileSamples.ascii("\r\n--" + boundary + "--\r\n"));

        try (TempFileWatcher watcher = new TempFileWatcher(marker)) {
            Thread.sleep(50);
            HttpResponse<String> response = client.send(authorized("/api/v1/test-probe/multipart")
                    .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                    .POST(BodyPublishers.ofByteArray(body)).build(), BodyHandlers.ofString());

            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(watcher.filesCarryingTheMarker())
                    .as("le temoin multipart doit etre vu par l'instrument ; fichiers recents vus : "
                            + watcher.filesSeen())
                    .isNotEmpty();
        }
    }

    // ---- contenu altere : connexion coupee

    private UUID cleanFileOfSize(int size) throws Exception {
        UUID id = UUID.fromString(JsonPath.read(uploadOverHttp("altere.pdf", FileSamples.pdf(size)).body(), "$.id"));
        runner.runNow(100);
        assertThat(api.statusOf(agency(agencyId), id)).isEqualTo("CLEAN");
        return id;
    }

    /** Remplace l'objet stocke par une copie dont un octet est modifie a {@code offset} (chiffre : un seul bit suffit). */
    private void tamperWithStoredObject(UUID fileId, long offset) throws Exception {
        String key = filesData.storageKey(fileId);
        byte[] stored = storage.get(key).readAllBytes();
        stored[(int) offset] ^= 0x01;
        storage.put(key, new java.io.ByteArrayInputStream(stored), stored.length);
    }

    @Test
    void aTamperedObjectCutsTheConnectionInTheMiddleOfTheDownload() throws Exception {
        UUID id = cleanFileOfSize(4 * 1024 * 1024);
        // Segment de 1 Mio : un octet dans le troisieme segment, apres que les deux premiers ont ete livres
        tamperWithStoredObject(id, 2L * 1024 * 1024 + 4096);

        HttpRequest request = authorized("/api/v1/files/files/" + id + "/content").GET().build();
        HttpResponse<java.io.InputStream> response = client.send(request, BodyHandlers.ofInputStream());
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Content-Length")).contains(String.valueOf(4 * 1024 * 1024));

        long[] received = {0};
        assertThatThrownBy(() -> {
            try (java.io.InputStream in = response.body()) {
                byte[] buffer = new byte[64 * 1024];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    received[0] += read;
                }
            }
        }).as("le client doit voir une erreur, jamais une fin propre").isInstanceOf(IOException.class);
        assertThat(received[0]).as("octets recus avant la coupure").isLessThan(4L * 1024 * 1024);
    }

    @Test
    void aTamperedObjectInTheFirstSegmentGivesAServerErrorBeforeAnyByteIsSent() throws Exception {
        UUID id = cleanFileOfSize(2 * 1024 * 1024);
        tamperWithStoredObject(id, 200);

        HttpResponse<byte[]> response = client.send(authorized("/api/v1/files/files/" + id + "/content").GET().build(),
                BodyHandlers.ofByteArray());

        assertThat(response.statusCode()).isEqualTo(500);
        assertThat(new String(response.body(), StandardCharsets.UTF_8)).doesNotContain("Exception", "stack",
                "agencies/", "Tink");
    }

    // ---- taille annoncee, vrais en-tetes

    @Test
    void aBodySentInChunksWithoutContentLengthIsRefusedWith411() throws Exception {
        HttpRequest request = authorized("/api/v1/files/folders/" + folder + "/files")
                .header("Content-Type", "application/octet-stream")
                .header("X-File-Name", FilesApi.encodeName("morceaux.pdf"))
                .POST(BodyPublishers.fromPublisher(BodyPublishers.ofByteArray(FileSamples.pdf()))).build();

        HttpResponse<String> response = client.send(request, BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(411);
        assertThat(JsonPath.<String>read(response.body(), "$.type")).isEqualTo("urn:agencysuite:problem:length-required");
        assertThat(filesData.countFiles(agencyId)).isZero();
    }

    @Test
    void anAnnouncedSizeOverTheLimitIsRefusedWithoutReadingTheBody() throws Exception {
        try (Socket socket = new Socket(InetAddress.getLoopbackAddress(), port)) {
            socket.setSoTimeout(20_000);
            OutputStream out = socket.getOutputStream();
            out.write(rawUploadHead(folder, "annonce.pdf", 26L * 1024 * 1024).getBytes(StandardCharsets.ISO_8859_1));
            out.write(FileSamples.pdf());
            out.flush();

            String response = readHttpResponse(socket);

            assertThat(response).startsWith("HTTP/1.1 413");
            assertThat(response).contains("urn:agencysuite:problem:file-too-large");
        }
        assertThat(filesData.countFiles(agencyId)).isZero();
    }

    @Test
    void aLyingContentLengthLongerThanWhatIsSentFailsAndLeavesNothing() throws Exception {
        byte[] sent = FileSamples.pdf(50_000);
        try (Socket socket = new Socket(InetAddress.getLoopbackAddress(), port)) {
            socket.setSoTimeout(30_000);
            OutputStream out = socket.getOutputStream();
            out.write(rawUploadHead(folder, "ment.pdf", 100_000).getBytes(StandardCharsets.ISO_8859_1));
            out.write(sent);
            out.flush();
            socket.shutdownOutput();
            socket.getInputStream().readAllBytes();
        }

        // Le depot echoue cote serveur (corps trop court) : la fiche et la reservation sont defaites
        long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while ((filesData.countFiles(agencyId) != 0 || filesData.usedBytes(agencyId) != 0)
                && System.nanoTime() < deadline) {
            Thread.sleep(100);
        }
        assertThat(filesData.countFiles(agencyId)).isZero();
        assertThat(filesData.usedBytes(agencyId)).isZero();
    }

    @Test
    void aLyingContentLengthShorterThanWhatIsSentOnlyKeepsTheAnnouncedBytes() throws Exception {
        // HTTP borne le corps a Content-Length : les octets en trop sont la requete suivante, jamais du contenu
        byte[] sent = FileSamples.pdf(30_000);
        try (Socket socket = new Socket(InetAddress.getLoopbackAddress(), port)) {
            socket.setSoTimeout(30_000);
            OutputStream out = socket.getOutputStream();
            out.write(rawUploadHead(folder, "court.pdf", 20_000).getBytes(StandardCharsets.ISO_8859_1));
            out.write(sent);
            out.flush();
            socket.shutdownOutput();
            socket.getInputStream().readAllBytes();
        }

        assertThat(filesData.countFiles(agencyId)).isEqualTo(1);
        assertThat(filesData.usedBytes(agencyId)).isEqualTo(20_000);
    }

    private String rawUploadHead(UUID folderId, String name, long contentLength) {
        return "POST /api/v1/files/folders/" + folderId + "/files HTTP/1.1\r\n"
                + "Host: localhost:" + port + "\r\n"
                + "Authorization: " + RealHttpTestConfiguration.bearer(agencyId) + "\r\n"
                + "Content-Type: application/octet-stream\r\n"
                + "X-File-Name: " + FilesApi.encodeName(name) + "\r\n"
                + "Content-Length: " + contentLength + "\r\n"
                + "Connection: close\r\n\r\n";
    }

    /**
     * Lit la reponse HTTP sur la connexion : ligne de statut, en-tetes, puis exactement {@code Content-Length} octets de
     * corps (le serveur peut garder la connexion ouverte tant que le corps de la requete n'est pas entierement recu :
     * on ne lit donc pas jusqu'a la fermeture).
     */
    private static String readHttpResponse(Socket socket) throws IOException {
        java.io.InputStream in = socket.getInputStream();
        StringBuilder head = new StringBuilder();
        int b;
        while ((b = in.read()) >= 0) {
            head.append((char) b);
            if (head.length() >= 4 && head.substring(head.length() - 4).equals("\r\n\r\n")) {
                break;
            }
        }
        String headers = head.toString();
        int length = 0;
        boolean chunked = false;
        for (String line : headers.split("\r\n")) {
            String lower = line.toLowerCase(java.util.Locale.ROOT);
            if (lower.startsWith("content-length:")) {
                length = Integer.parseInt(line.substring("content-length:".length()).strip());
            }
            chunked |= lower.startsWith("transfer-encoding:") && lower.contains("chunked");
        }
        if (chunked) {
            // Corps en morceaux : jusqu'au morceau de longueur zero qui le termine
            StringBuilder body = new StringBuilder();
            while ((b = in.read()) >= 0) {
                body.append((char) b);
                if (body.length() >= 5 && body.substring(body.length() - 5).equals("0\r\n\r\n")) {
                    break;
                }
            }
            return headers + body;
        }
        byte[] body = in.readNBytes(length);
        return headers + new String(body, StandardCharsets.UTF_8);
    }
}
