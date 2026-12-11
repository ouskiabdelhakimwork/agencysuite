package ma.agencysuite.files.api;

import static ma.agencysuite.TestTokens.agency;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import ma.agencysuite.crm.CrmApi;
import ma.agencysuite.files.FakeClamd;
import ma.agencysuite.files.FileSamples;
import ma.agencysuite.files.FilesApi;
import ma.agencysuite.files.FilesTest;
import ma.agencysuite.files.FilesTestData;
import ma.agencysuite.files.application.FileMaintenance;
import ma.agencysuite.files.application.TestStorageQuota;
import ma.agencysuite.platform.PlatformTestData;
import ma.agencysuite.shared.tasks.TaskRunnerAccess;
import ma.agencysuite.shared.tenant.AgencyId;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Journaux (etape 6, lot 2a) : ni nom de fichier, ni contenu, ni signature personnelle dans les journaux, quel que
 * soit le parcours (depot, analyse saine ou infectee, echec de l'antivirus, telechargement, refus de type, nom
 * invalide, quota). Le nom d'un fichier peut contenir un nom de personne.
 */
@FilesTest
@TestPropertySource(properties = "agencysuite.files.scan-max-attempts=2")
@ExtendWith(OutputCaptureExtension.class)
class FilesLogsTest {

    private static final String NAME_MARKER = "NOM-DE-PASSAGER-QUI-NE-DOIT-JAMAIS-ETRE-LOGUE";
    private static final String CONTENT_MARKER = "CONTENU-CONFIDENTIEL-QUI-NE-DOIT-JAMAIS-ETRE-LOGUE";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private PlatformTestData data;
    @Autowired
    private FilesTestData filesData;
    @Autowired
    private TaskRunnerAccess runner;
    @Autowired
    private FileMaintenance maintenance;

    private final String suffix = PlatformTestData.randomSuffix();
    private FilesApi api;
    private UUID agencyId;
    private UUID customerId;
    private UUID folder;

    @BeforeEach
    void createAgency() throws Exception {
        FakeClamd.clean();
        api = new FilesApi(mvc);
        agencyId = data.createAgency("flog-" + suffix);
        data.subscribe(agencyId, "STARTER");
        customerId = new CrmApi(mvc).createOk(agency(agencyId), CrmApi.individual("Client Journaux " + suffix));
        folder = api.folderId(agency(agencyId), "customer", customerId, "MISC");
    }

    @AfterEach
    void cleanUp() {
        FakeClamd.clean();
        TestStorageQuota.clear(new AgencyId(agencyId));
        data.deleteAgenciesWithSuffix(suffix);
    }

    @Test
    void noFileNameAndNoContentReachesTheLogsWhateverTheOutcome(CapturedOutput output) throws Exception {
        byte[] secret = FileSamples.concat(FileSamples.ascii(CONTENT_MARKER), FileSamples.ascii("\n"));

        // Depot reussi, analyse saine, telechargement
        UUID clean = api.uploadOk(agency(agencyId), folder, NAME_MARKER + "-sain.txt", secret);
        runner.runNow(100);
        api.content(agency(agencyId), clean);
        // Infecte
        FakeClamd.finding("Win.Test.Journaux");
        UUID infected = api.uploadOk(agency(agencyId), folder, NAME_MARKER + "-infecte.txt", secret);
        runner.runNow(100);
        // Antivirus indisponible jusqu'a SCAN_FAILED, puis relance
        FakeClamd.down();
        UUID failing = api.uploadOk(agency(agencyId), folder, NAME_MARKER + "-echec.txt", secret);
        runner.runNow(100);
        filesData.makeTasksReady(agencyId);
        runner.runNow(100);
        api.rescan(agency(agencyId), failing);
        // Refus de type, nom invalide, type annonce, quota
        api.upload(agency(agencyId), folder, NAME_MARKER + ".svg", FileSamples.svg());
        api.upload(agency(agencyId), folder, NAME_MARKER + "/interdit.txt", secret);
        api.uploadWithHeader(agency(agencyId), folder, NAME_MARKER + "-non-encode.txt", secret);
        TestStorageQuota.set(new AgencyId(agencyId), 10);
        api.upload(agency(agencyId), folder, NAME_MARKER + "-quota.txt", secret);
        // Lectures
        api.get(agency(agencyId), infected);
        api.list(agency(agencyId), folder);
        api.content(agency(agencyId), infected);

        assertThat(output.getAll()).doesNotContain(NAME_MARKER).doesNotContain(CONTENT_MARKER);
        assertThat(output.getAll()).as("l'echec de l'antivirus est journalise (code), sans nom ni contenu")
                .contains("FILE_SCAN");
    }

    /**
     * Lot 2b : dossiers, renommage, deplacement, corbeille, restauration, purge par la maintenance et refus (nom invalide,
     * reserve, deja pris, extension, dossier type) : ni nom de fichier ni nom de dossier dans les journaux.
     */
    @Test
    void noFileNorFolderNameReachesTheLogsDuringManagementAndMaintenance(CapturedOutput output) throws Exception {
        var token = agency(agencyId);
        byte[] content = FileSamples.concat(FileSamples.ascii(CONTENT_MARKER), FileSamples.ascii("\n"));
        UUID created = api.createFolderOk(token, folder, NAME_MARKER + "-dossier");
        UUID target = api.createFolderOk(token, folder, NAME_MARKER + "-cible");
        api.renameFolder(token, created, NAME_MARKER + "-renomme");
        api.moveFolder(token, created, target);
        api.createFolder(token, folder, NAME_MARKER + "-cible");
        api.createFolder(token, folder, NAME_MARKER + "/interdit");
        api.createRootFolder(token, "customer", customerId, "MISC");
        api.renameFolder(token, folder, NAME_MARKER);

        UUID file = api.uploadOk(token, created, NAME_MARKER + "-fichier.txt", content);
        runner.runNow(100);
        api.renameFile(token, file, NAME_MARKER + "-renomme.txt");
        api.renameFile(token, file, NAME_MARKER + ".pdf");
        api.moveFile(token, file, target);
        api.deleteFile(token, file);
        api.restoreFile(token, file);
        api.deleteFile(token, file);
        api.deleteFolder(token, created);
        api.trash(token, "customer", customerId);
        api.usage(token);
        filesData.backdateDeletedAt(file, java.time.Duration.ofDays(31));
        maintenance.runOnce();

        assertThat(filesData.fileExists(file)).isFalse();
        assertThat(output.getAll()).doesNotContain(NAME_MARKER).doesNotContain(CONTENT_MARKER);
    }
}
