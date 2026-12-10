package ma.agencysuite.files.application;

import static ma.agencysuite.TestTokens.agency;
import static ma.agencysuite.files.FilesApi.expectProblem;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import ma.agencysuite.crm.CrmApi;
import ma.agencysuite.files.FakeClamd;
import ma.agencysuite.files.FileSamples;
import ma.agencysuite.files.FilesApi;
import ma.agencysuite.files.FilesTest;
import ma.agencysuite.files.FilesTestData;
import ma.agencysuite.files.FilesTestData.TaskRow;
import ma.agencysuite.iam.AuditTestData;
import ma.agencysuite.platform.PlatformTestData;
import ma.agencysuite.shared.antivirus.EicarTestContent;
import ma.agencysuite.shared.crypto.EncryptedObjectStore;
import ma.agencysuite.shared.tasks.TaskQueue;
import ma.agencysuite.shared.tasks.TaskRunnerAccess;
import ma.agencysuite.shared.tenant.AgencyId;
import ma.agencysuite.shared.tenant.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Analyse antivirus des fichiers (tache {@code FILE_SCAN}) avec le faux serveur clamd du lot 1b : sain, infecte (contenu
 * efface du stockage, espace libere), antivirus indisponible puis retabli, {@code SCAN_FAILED} puis relance.
 * Le parcours avec le vrai ClamAV est dans {@code FileScanWithRealClamavTest}.
 *
 * <p>Deux tentatives au plus par tache dans ce contexte ({@code scan-max-attempts}) pour atteindre {@code SCAN_FAILED}
 * sans attendre les delais de reprise reels ; la valeur par defaut (10) est verifiee par {@code FileUploadApiTest}.
 */
@FilesTest
@TestPropertySource(properties = "agencysuite.files.scan-max-attempts=2")
class FileScanTest {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private PlatformTestData data;
    @Autowired
    private FilesTestData filesData;
    @Autowired
    private AuditTestData audit;
    @Autowired
    private TaskRunnerAccess runner;
    @Autowired
    private EncryptedObjectStore store;
    @Autowired
    private TaskQueue queue;
    @Autowired
    private TransactionTemplate transaction;

    private final String suffix = PlatformTestData.randomSuffix();
    private FilesApi api;
    private UUID agencyId;
    private UUID folder;

    @BeforeEach
    void createAgencyAndFolder() throws Exception {
        FakeClamd.clean();
        api = new FilesApi(mvc);
        agencyId = data.createAgency("fscan-" + suffix);
        data.subscribe(agencyId, "STARTER");
        UUID customer = new CrmApi(mvc).createOk(agency(agencyId), CrmApi.individual("Client Scan " + suffix));
        folder = api.folderId(agency(agencyId), "customer", customer, "MISC");
    }

    @AfterEach
    void cleanUp() {
        FakeClamd.clean();
        data.deleteAgenciesWithSuffix(suffix);
    }

    private void runTasks() {
        runner.runNow(100);
    }

    private boolean objectExists(UUID fileId) {
        return TenantContext.callAsAgency(new AgencyId(agencyId),
                () -> store.exists(filesData.storageKey(fileId)));
    }

    @Test
    void aCleanVerdictMakesTheFileCleanAndDownloadable() throws Exception {
        byte[] content = FileSamples.pdf(5000);
        UUID id = api.uploadOk(agency(agencyId), folder, "sain.pdf", content);
        assertThat(api.statusOf(agency(agencyId), id)).isEqualTo("PENDING");

        runTasks();

        api.get(agency(agencyId), id).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CLEAN"))
                .andExpect(jsonPath("$.scannedAt").isNotEmpty())
                .andExpect(jsonPath("$.scanSignature").doesNotExist());
        assertThat(filesData.scanTasks(id)).extracting(TaskRow::status).containsExactly("DONE");
        assertThat(filesData.usedBytes(agencyId)).isEqualTo(5000);
        assertThat(objectExists(id)).isTrue();
    }

    @Test
    void anInfectedVerdictQuarantinesErasesTheContentFreesTheSpaceAndAudits() throws Exception {
        FakeClamd.finding("Eicar-Test-Signature");
        UUID id = api.uploadOk(agency(agencyId), folder, "infecte.txt", EicarTestContent.bytes());
        assertThat(objectExists(id)).isTrue();
        assertThat(filesData.usedBytes(agencyId)).isEqualTo(EicarTestContent.bytes().length);

        runTasks();

        // La fiche reste visible avec le motif ; le contenu est efface ; l'espace est libere
        api.get(agency(agencyId), id).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("INFECTED"))
                .andExpect(jsonPath("$.scanSignature").value("Eicar-Test-Signature"))
                .andExpect(jsonPath("$.scannedAt").isNotEmpty());
        assertThat(objectExists(id)).isFalse();
        assertThat(filesData.usedBytes(agencyId)).isZero();
        assertThat(filesData.scanTasks(id)).extracting(TaskRow::status).containsExactly("DONE");
        List<AuditTestData.Row> infected = audit.entries(agencyId).stream()
                .filter(row -> row.action().equals("FILE_INFECTED")).toList();
        assertThat(infected).hasSize(1);
        assertThat(infected.get(0).actorType()).isEqualTo("SYSTEM");
        assertThat(infected.get(0).entityId()).isEqualTo(id.toString());
        assertThat(infected.get(0).details()).contains("Eicar-Test-Signature").doesNotContain("infecte");
        // La fiche infectee figure toujours dans la liste, avec son statut
        api.list(agency(agencyId), folder).andExpect(jsonPath("$.items[0].status").value("INFECTED"));
    }

    @Test
    void anInfectedFileIsNeverDownloadable() throws Exception {
        FakeClamd.finding("Win.Test.Signature");
        UUID id = api.uploadOk(agency(agencyId), folder, "infecte.txt", FileSamples.text());
        runTasks();

        expectProblem(api.content(agency(agencyId), id), 409, "file-infected");
    }

    @Test
    void anUnavailableAntivirusLeavesTheFileInQuarantineAndTheTaskIsRetried() throws Exception {
        FakeClamd.down();
        UUID id = api.uploadOk(agency(agencyId), folder, "attente.pdf", FileSamples.pdf());

        runTasks();

        assertThat(api.statusOf(agency(agencyId), id)).isEqualTo("PENDING");
        TaskRow afterFailure = filesData.scanTasks(id).get(0);
        assertThat(afterFailure.status()).isEqualTo("PENDING");
        assertThat(afterFailure.attempts()).isEqualTo(1);
        assertThat(afterFailure.lastErrorCode()).startsWith("ANTIVIRUS_");
        expectProblem(api.content(agency(agencyId), id), 409, "file-quarantined");
        assertThat(objectExists(id)).isTrue();
    }

    @Test
    void theFileBecomesCleanWhenTheAntivirusComesBack() throws Exception {
        FakeClamd.down();
        UUID id = api.uploadOk(agency(agencyId), folder, "retabli.pdf", FileSamples.pdf());
        runTasks();
        assertThat(api.statusOf(agency(agencyId), id)).isEqualTo("PENDING");

        FakeClamd.clean();
        filesData.makeTasksReady(agencyId);
        runTasks();

        assertThat(api.statusOf(agency(agencyId), id)).isEqualTo("CLEAN");
        assertThat(filesData.scanTasks(id)).extracting(TaskRow::status).containsExactly("DONE");
    }

    @Test
    void afterTheLastAttemptTheFileIsScanFailedStillInQuarantineAndRescanMakesItCleanLater() throws Exception {
        FakeClamd.down();
        UUID id = api.uploadOk(agency(agencyId), folder, "echec.pdf", FileSamples.pdf(4000));
        runTasks();
        filesData.makeTasksReady(agencyId);
        runTasks();

        api.get(agency(agencyId), id).andExpect(jsonPath("$.status").value("SCAN_FAILED"));
        assertThat(filesData.scanTasks(id)).extracting(TaskRow::status).containsExactly("FAILED");
        // Toujours en quarantaine, le contenu est conserve, l'espace reste compte
        expectProblem(api.content(agency(agencyId), id), 409, "file-quarantined");
        assertThat(objectExists(id)).isTrue();
        assertThat(filesData.usedBytes(agencyId)).isEqualTo(4000);

        // Relance par l'auteur (ici le gerant) une fois l'antivirus revenu
        FakeClamd.clean();
        api.rescan(agency(agencyId), id).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PENDING"));
        assertThat(filesData.scanTasks(id)).extracting(TaskRow::status).containsExactly("FAILED", "PENDING");
        runTasks();

        assertThat(api.statusOf(agency(agencyId), id)).isEqualTo("CLEAN");
        assertThat(filesData.usedBytes(agencyId)).isEqualTo(4000);
    }

    @Test
    void aRescanOnAFileThatDidNotFailIsRefused() throws Exception {
        UUID pending = api.uploadOk(agency(agencyId), folder, "attente.pdf", FileSamples.pdf());
        expectProblem(api.rescan(agency(agencyId), pending), 409, "file-not-rescannable");

        runTasks();

        expectProblem(api.rescan(agency(agencyId), pending), 409, "file-not-rescannable");
    }

    @Test
    void runningTheTaskTwiceHasNoSecondEffect() throws Exception {
        FakeClamd.finding("Win.Test.Twice");
        UUID id = api.uploadOk(agency(agencyId), folder, "deux-fois.txt", FileSamples.text());
        runTasks();
        api.get(agency(agencyId), id).andExpect(jsonPath("$.status").value("INFECTED"));

        // Une seconde tache pour le meme fichier (rejeu apres une panne : une instance meurt avant le passage a DONE)
        TenantContext.runAsAgency(new AgencyId(agencyId), () -> transaction.executeWithoutResult(
                s -> queue.enqueue(FileScans.TASK_TYPE, Map.of("fileId", id.toString()))));
        FakeClamd.clean();
        runTasks();

        api.get(agency(agencyId), id).andExpect(jsonPath("$.status").value("INFECTED"));
        assertThat(filesData.usedBytes(agencyId)).isZero();
        assertThat(filesData.scanTasks(id)).extracting(TaskRow::status).containsExactly("DONE", "DONE");
        assertThat(audit.entries(agencyId).stream().filter(row -> row.action().equals("FILE_INFECTED"))).hasSize(1);
    }

    @Test
    void aTaskForAFileThatNoLongerExistsEndsWithoutError() throws Exception {
        UUID id = api.uploadOk(agency(agencyId), folder, "disparu.pdf", FileSamples.pdf());
        // Fiche supprimee (par le nettoyage ou la purge du lot 2b) avant l'analyse
        filesData.deleteFileRow(id);

        runTasks();

        assertThat(filesData.scanTasks(id)).extracting(TaskRow::status).containsExactly("DONE");
    }
}
