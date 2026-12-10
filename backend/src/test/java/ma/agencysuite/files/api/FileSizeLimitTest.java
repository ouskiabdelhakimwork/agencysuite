package ma.agencysuite.files.api;

import static ma.agencysuite.TestTokens.agency;
import static ma.agencysuite.files.FilesApi.expectProblem;
import static ma.agencysuite.files.FilesApi.sha256;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.util.UUID;
import ma.agencysuite.crm.CrmApi;
import ma.agencysuite.files.FakeClamd;
import ma.agencysuite.files.FileSamples;
import ma.agencysuite.files.FilesApi;
import ma.agencysuite.files.FilesTest;
import ma.agencysuite.files.FilesTestData;
import ma.agencysuite.platform.PlatformTestData;
import ma.agencysuite.shared.tasks.TaskRunnerAccess;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Limite de taille par defaut (25 Mio, {@code agencysuite.files.max-file-size}) : la limite exacte est acceptee, un octet
 * de plus est refuse avant toute lecture du corps ; un depot de 25 Mio traverse chiffrement, stockage, analyse et
 * telechargement (octet pour octet). Les durees mesurees sont ecrites dans la sortie ({@code [mesure]}), reprises dans le
 * compte rendu.
 */
@FilesTest
class FileSizeLimitTest {

    private static final int LIMIT = 25 * 1024 * 1024;

    @Autowired
    private MockMvc mvc;
    @Autowired
    private PlatformTestData data;
    @Autowired
    private FilesTestData filesData;
    @Autowired
    private TaskRunnerAccess runner;

    private final String suffix = PlatformTestData.randomSuffix();
    private FilesApi api;
    private UUID agencyId;
    private UUID folder;

    @BeforeEach
    void createAgency() throws Exception {
        FakeClamd.clean();
        api = new FilesApi(mvc);
        agencyId = data.createAgency("fsize-" + suffix);
        data.subscribe(agencyId, "STARTER");
        UUID customer = new CrmApi(mvc).createOk(agency(agencyId), CrmApi.individual("Client Taille " + suffix));
        folder = api.folderId(agency(agencyId), "customer", customer, "MISC");
    }

    @AfterEach
    void cleanUp() {
        data.deleteAgenciesWithSuffix(suffix);
    }

    @Test
    void aFileOfExactlyTheLimitIsAcceptedScannedAndDownloadedIdentically() throws Exception {
        byte[] content = FileSamples.pdf(LIMIT);

        long start = System.nanoTime();
        String json = api.upload(agency(agencyId), folder, "limite.pdf", content).andExpect(status().isCreated())
                .andExpect(jsonPath("$.size").value(LIMIT)).andExpect(jsonPath("$.sha256").value(sha256(content)))
                .andReturn().getResponse().getContentAsString();
        Duration upload = Duration.ofNanos(System.nanoTime() - start);
        UUID id = UUID.fromString(com.jayway.jsonpath.JsonPath.read(json, "$.id"));

        start = System.nanoTime();
        runner.runNow(100);
        Duration scan = Duration.ofNanos(System.nanoTime() - start);
        assertThat(api.statusOf(agency(agencyId), id)).isEqualTo("CLEAN");

        start = System.nanoTime();
        api.content(agency(agencyId), id).andExpect(status().isOk()).andExpect(content().bytes(content));
        Duration download = Duration.ofNanos(System.nanoTime() - start);

        System.out.println("[mesure] fichier de 25 Mio, faux antivirus, MockMvc, PostgreSQL et SeaweedFS reels : depot "
                + upload.toMillis() + " ms, analyse " + scan.toMillis() + " ms, telechargement " + download.toMillis()
                + " ms");
        assertThat(filesData.usedBytes(agencyId)).isEqualTo(LIMIT);
    }

    @Test
    void oneByteOverTheLimitIsRefusedBeforeTheBodyIsRead() throws Exception {
        byte[] content = FileSamples.pdf(LIMIT + 1);

        expectProblem(api.upload(agency(agencyId), folder, "trop-gros.pdf", content), 413, "file-too-large")
                .andExpect(jsonPath("$.maxBytes").value(LIMIT));

        assertThat(filesData.countFiles(agencyId)).isZero();
        assertThat(filesData.usedBytes(agencyId)).isZero();
    }
}
