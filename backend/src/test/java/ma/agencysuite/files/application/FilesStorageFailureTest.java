package ma.agencysuite.files.application;

import static ma.agencysuite.TestTokens.agency;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.ByteArrayInputStream;
import java.time.Duration;
import java.util.UUID;
import ma.agencysuite.crm.CrmApi;
import ma.agencysuite.files.FakeClamd;
import ma.agencysuite.files.FileSamples;
import ma.agencysuite.files.FilesApi;
import ma.agencysuite.files.FilesTest;
import ma.agencysuite.files.FilesTestData;
import ma.agencysuite.iam.AuditTestData;
import ma.agencysuite.platform.PlatformTestData;
import ma.agencysuite.shared.crypto.EncryptedObjectStore;
import ma.agencysuite.shared.storage.StorageException;
import ma.agencysuite.shared.tasks.TaskRunnerAccess;
import ma.agencysuite.shared.tenant.AgencyId;
import ma.agencysuite.shared.tenant.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Stockage qui refuse d'effacer un objet (etape 6, lot 2b) : rien n'est a moitie fait.
 *
 * <ul>
 *   <li><b>Verdict {@code INFECTED}</b> : le verdict et l'effacement de l'objet sont dans la meme transaction, l'effacement
 *       etant le dernier geste avant la validation. S'il echoue, la transaction est annulee : le fichier reste
 *       {@code PENDING}, son espace compte toujours, la tache est reprogrammee. Il n'existe donc jamais de fiche
 *       {@code INFECTED} dont l'objet soit reste : c'est pourquoi la maintenance n'a pas de quatrieme travail « objets
 *       restes apres un INFECTED ».</li>
 *   <li><b>Maintenance</b> : un fichier dont l'objet ne s'efface pas reste intact (fiche, espace, pas d'audit) et est
 *       retraite au passage suivant ; les autres sont traites.</li>
 * </ul>
 */
@FilesTest
class FilesStorageFailureTest {

    @MockitoSpyBean
    private EncryptedObjectStore store;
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
    private FileMaintenance maintenance;

    private final String suffix = PlatformTestData.randomSuffix();
    private FilesApi api;
    private UUID agencyId;
    private JwtRequestPostProcessor manager;
    private UUID misc;

    @BeforeEach
    void createAgency() throws Exception {
        FakeClamd.clean();
        api = new FilesApi(mvc);
        agencyId = data.createAgency("fsf-" + suffix);
        data.subscribe(agencyId, "STARTER");
        manager = agency(agencyId);
        UUID customer = new CrmApi(mvc).createOk(manager, CrmApi.individual("Client Stockage " + suffix));
        misc = api.folderId(manager, "customer", customer, "MISC");
    }

    @AfterEach
    void cleanUp() {
        Mockito.reset(store);
        FakeClamd.clean();
        data.deleteAgenciesWithSuffix(suffix);
    }

    @Test
    void anInfectedVerdictIsAtomicWithTheErasureOfTheContent() throws Exception {
        FakeClamd.finding("Win.Test.Atomique");
        UUID file = api.uploadOk(manager, misc, "infecte.pdf", FileSamples.pdf(3000));
        String key = filesData.storageKey(file);
        doThrow(new StorageException("stockage coupe")).when(store).delete(anyString());

        runner.runNow(100);

        // Rien n'est a moitie fait : ni verdict, ni espace libere, ni audit ; l'objet est la, la tache reprendra
        assertThat(filesData.statusOf(file)).isEqualTo("PENDING");
        assertThat(filesData.usedBytes(agencyId)).isEqualTo(3000);
        assertThat(audit.entries(agencyId)).noneMatch(e -> "FILE_INFECTED".equals(e.action()));
        assertThat(objectExists(key)).isTrue();
        assertThat(filesData.scanTasks(file)).extracting(FilesTestData.TaskRow::status).containsExactly("PENDING");

        Mockito.reset(store);
        filesData.makeTasksReady(agencyId);
        runner.runNow(100);

        assertThat(filesData.statusOf(file)).isEqualTo("INFECTED");
        assertThat(filesData.usedBytes(agencyId)).isZero();
        assertThat(objectExists(key)).as("l'objet est efface avec le verdict").isFalse();
    }

    @Test
    void aPurgeThatCannotEraseTheObjectLeavesTheFileIntactAndIsRetriedNextPass() throws Exception {
        UUID stuck = uploadAndTrashLongAgo("coince.pdf");
        long used = filesData.usedBytes(agencyId);
        String key = filesData.storageKey(stuck);
        doThrow(new StorageException("stockage coupe")).when(store).delete(anyString());

        FileMaintenance.Result failed = maintenance.runOnce();

        assertThat(failed.failures()).isGreaterThanOrEqualTo(1);
        assertThat(filesData.fileExists(stuck)).isTrue();
        assertThat(filesData.usedBytes(agencyId)).isEqualTo(used);
        assertThat(audit.entries(agencyId)).noneMatch(e -> "FILE_PURGED".equals(e.action()));
        assertThat(objectExists(key)).isTrue();

        Mockito.reset(store);
        maintenance.runOnce();

        assertThat(filesData.fileExists(stuck)).isFalse();
        assertThat(filesData.usedBytes(agencyId)).isZero();
        assertThat(objectExists(key)).isFalse();
        assertThat(audit.entries(agencyId)).filteredOn(e -> "FILE_PURGED".equals(e.action())).hasSize(1);
    }

    @Test
    void anInterruptedUploadWhoseObjectCannotBeErasedStaysForTheNextPass() throws Exception {
        UUID abandoned = filesData.insertAbandonedUpload(agencyId, misc, 2048, Duration.ofHours(2));
        String key = filesData.storageKey(abandoned);
        byte[] content = FileSamples.pdf(2048);
        TenantContext.runAsAgency(new AgencyId(agencyId),
                () -> store.put(key, new ByteArrayInputStream(content), content.length));
        doThrow(new StorageException("stockage coupe")).when(store).delete(anyString());

        maintenance.runOnce();

        assertThat(filesData.fileExists(abandoned)).isTrue();
        assertThat(filesData.usedBytes(agencyId)).isEqualTo(2048);

        Mockito.reset(store);
        maintenance.runOnce();

        assertThat(filesData.fileExists(abandoned)).isFalse();
        assertThat(filesData.usedBytes(agencyId)).isZero();
        assertThat(objectExists(key)).isFalse();
    }

    private UUID uploadAndTrashLongAgo(String name) throws Exception {
        UUID file = api.uploadOk(manager, misc, name, FileSamples.pdf());
        runner.runNow(100);
        api.deleteFile(manager, file).andExpect(status().isNoContent());
        filesData.backdateDeletedAt(file, Duration.ofDays(40));
        return file;
    }

    private boolean objectExists(String key) {
        return TenantContext.callAsAgency(new AgencyId(agencyId), () -> store.exists(key));
    }
}
