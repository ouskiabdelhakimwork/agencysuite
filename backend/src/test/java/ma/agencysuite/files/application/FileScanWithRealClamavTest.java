package ma.agencysuite.files.application;

import static ma.agencysuite.TestTokens.agency;
import static ma.agencysuite.files.FilesApi.expectProblem;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.util.UUID;
import ma.agencysuite.SeaweedFsTestConfiguration;
import ma.agencysuite.TestcontainersConfiguration;
import ma.agencysuite.crm.CrmApi;
import ma.agencysuite.files.FileSamples;
import ma.agencysuite.files.FilesApi;
import ma.agencysuite.files.FilesTestConfiguration;
import ma.agencysuite.files.FilesTestData;
import ma.agencysuite.files.RealClamavTestConfiguration;
import ma.agencysuite.platform.PlatformTestData;
import ma.agencysuite.shared.antivirus.EicarTestContent;
import ma.agencysuite.shared.tasks.TaskRunnerAccess;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Parcours complet avec le <b>vrai ClamAV</b> (conteneur du lot 1b) : depot de la chaine EICAR (construite en memoire,
 * jamais sur disque) &rarr; {@code PENDING} &rarr; analyse &rarr; {@code INFECTED}, contenu efface, espace libere ; un
 * contenu neutre devient {@code CLEAN} et se telecharge. Mesure la duree de l'analyse d'un fichier de 25 Mio
 * ({@code [mesure]} dans la sortie).
 *
 * <p>La configuration importe {@link FilesTestConfiguration} (quota remplacable) puis {@link RealClamavTestConfiguration},
 * dont les proprietes de l'antivirus l'emportent sur celles du faux clamd.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, SeaweedFsTestConfiguration.class, FilesTestConfiguration.class,
        RealClamavTestConfiguration.class})
class FileScanWithRealClamavTest {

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
        api = new FilesApi(mvc);
        agencyId = data.createAgency("freal-" + suffix);
        data.subscribe(agencyId, "BUSINESS");
        UUID customer = new CrmApi(mvc).createOk(agency(agencyId), CrmApi.individual("Client ClamAV " + suffix));
        folder = api.folderId(agency(agencyId), "customer", customer, "MISC");
    }

    @AfterEach
    void cleanUp() {
        data.deleteAgenciesWithSuffix(suffix);
    }

    @Test
    void theEicarTestFileEndsInfectedWithItsContentErasedAndTheSpaceFreed() throws Exception {
        byte[] eicar = EicarTestContent.bytes();
        UUID id = api.uploadOk(agency(agencyId), folder, "eicar.txt", eicar);
        api.get(agency(agencyId), id).andExpect(jsonPath("$.status").value("PENDING"));
        expectProblem(api.content(agency(agencyId), id), 409, "file-quarantined");

        runner.runNow(100);

        api.get(agency(agencyId), id).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("INFECTED"))
                .andExpect(jsonPath("$.scanSignature").value(org.hamcrest.Matchers.containsStringIgnoringCase("eicar")));
        expectProblem(api.content(agency(agencyId), id), 409, "file-infected");
        assertThat(filesData.usedBytes(agencyId)).isZero();
    }

    @Test
    void aNeutralContentBecomesCleanAndIsDownloadable() throws Exception {
        byte[] pdf = FileSamples.pdf(100_000);
        UUID id = api.uploadOk(agency(agencyId), folder, "neutre.pdf", pdf);

        runner.runNow(100);

        api.get(agency(agencyId), id).andExpect(jsonPath("$.status").value("CLEAN"));
        api.content(agency(agencyId), id).andExpect(status().isOk()).andExpect(content().bytes(pdf));
    }

    @Test
    void anEicarStringInsideAnOfficeArchiveIsDetectedToo() throws Exception {
        // Un .docx dont une entree supplementaire contient la chaine de test : ClamAV ouvre l'archive
        byte[] docx = FileSamples.docxWithExtraEntry("word/embeddings/test.com", EicarTestContent.bytes());
        UUID id = api.uploadOk(agency(agencyId), folder, "piege.docx", docx);

        runner.runNow(100);

        api.get(agency(agencyId), id).andExpect(jsonPath("$.status").value("INFECTED"));
    }

    @Test
    void aNeutralFileOf25MiBIsScannedByTheRealAntivirus() throws Exception {
        byte[] pdf = FileSamples.pdf(25 * 1024 * 1024);
        UUID id = api.uploadOk(agency(agencyId), folder, "gros.pdf", pdf);

        long start = System.nanoTime();
        runner.runNow(100);
        Duration scan = Duration.ofNanos(System.nanoTime() - start);

        api.get(agency(agencyId), id).andExpect(jsonPath("$.status").value("CLEAN"));
        System.out.println("[mesure] analyse d'un fichier de 25 Mio par le vrai ClamAV (flux dechiffre) : "
                + scan.toMillis() + " ms");
    }
}
