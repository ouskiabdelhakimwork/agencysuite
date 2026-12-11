package ma.agencysuite.files.application;

import static ma.agencysuite.TestTokens.agency;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.persistence.EntityManager;
import java.io.ByteArrayInputStream;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import ma.agencysuite.crm.CrmApi;
import ma.agencysuite.files.FakeClamd;
import ma.agencysuite.files.FileSamples;
import ma.agencysuite.files.FilesApi;
import ma.agencysuite.files.FilesTest;
import ma.agencysuite.files.FilesTestData;
import ma.agencysuite.iam.AuditTestData;
import ma.agencysuite.platform.PlatformTestData;
import ma.agencysuite.shared.crypto.EncryptedObjectStore;
import ma.agencysuite.shared.tasks.TaskRunnerAccess;
import ma.agencysuite.shared.tenant.AgencyId;
import ma.agencysuite.shared.tenant.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Maintenance periodique des fichiers (etape 6, lot 2b) : envois interrompus, analyses perdues, purge de la corbeille,
 * chaque agence dans son propre perimetre, rejouable sans effet double, deux instances en parallele sans double
 * traitement, fichier verrouille par une autre instance saute. Le temps passe en vieillissant les LIGNES en base (la
 * fonction SQL V15 refuse une horloge qui s'ecarte de celle de la base).
 *
 * <p>Les compteurs de {@link FileMaintenance.Result} portent sur toutes les agences de la base : les tests verifient
 * l'etat de leurs propres fichiers, et n'utilisent ces compteurs qu'avec « au moins ».
 */
@FilesTest
class FileMaintenanceTest {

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
    @Autowired
    private EncryptedObjectStore store;
    @Autowired
    private TransactionTemplate transaction;
    @Autowired
    private EntityManager entityManager;
    @Autowired
    private ApplicationContext context;

    private final String suffix = PlatformTestData.randomSuffix();
    private FilesApi api;
    private UUID agencyA;
    private UUID agencyB;
    private JwtRequestPostProcessor managerA;
    private JwtRequestPostProcessor managerB;
    private UUID miscA;
    private UUID miscB;

    @BeforeEach
    void createTwoAgencies() throws Exception {
        FakeClamd.clean();
        api = new FilesApi(mvc);
        agencyA = data.createAgency("fmt-a-" + suffix);
        agencyB = data.createAgency("fmt-b-" + suffix);
        data.subscribe(agencyA, "STARTER");
        data.subscribe(agencyB, "STARTER");
        managerA = agency(agencyA);
        managerB = agency(agencyB);
        miscA = api.folderId(managerA, "customer", new CrmApi(mvc).createOk(managerA, CrmApi.individual("Client A "
                + suffix)), "MISC");
        miscB = api.folderId(managerB, "customer", new CrmApi(mvc).createOk(managerB, CrmApi.individual("Client B "
                + suffix)), "MISC");
    }

    @AfterEach
    void cleanUp() {
        FakeClamd.clean();
        data.deleteAgenciesWithSuffix(suffix);
    }

    // ---- 1. envois interrompus

    @Test
    void anInterruptedUploadIsCleanedUpWithItsObjectAndItsReservation() throws Exception {
        byte[] content = FileSamples.pdf(4096);
        UUID abandoned = filesData.insertAbandonedUpload(agencyA, miscA, content.length, Duration.ofHours(2));
        String key = filesData.storageKey(abandoned);
        putObject(agencyA, key, content);
        // Un envoi qui n'est jamais arrive jusqu'au stockage (pas d'objet), et un envoi encore recent
        UUID withoutObject = filesData.insertAbandonedUpload(agencyA, miscA, 1000, Duration.ofHours(3));
        UUID recent = filesData.insertAbandonedUpload(agencyA, miscA, 500, Duration.ofMinutes(20));
        assertThat(filesData.usedBytes(agencyA)).isEqualTo(4096 + 1000 + 500);

        FileMaintenance.Result result = maintenance.runOnce();

        assertThat(result.abandonedUploads()).isGreaterThanOrEqualTo(2);
        assertThat(filesData.fileExists(abandoned)).isFalse();
        assertThat(filesData.fileExists(withoutObject)).isFalse();
        assertThat(objectExists(agencyA, key)).isFalse();
        assertThat(filesData.fileExists(recent)).as("un envoi de 20 minutes n'est pas interrompu").isTrue();
        assertThat(filesData.usedBytes(agencyA)).isEqualTo(500);
    }

    @Test
    void aSecondPassChangesNothing() throws Exception {
        UUID abandoned = filesData.insertAbandonedUpload(agencyA, miscA, 700, Duration.ofHours(2));
        UUID trashed = uploadAndTrash(managerA, miscA, "a.pdf", Duration.ofDays(31));

        maintenance.runOnce();
        assertThat(purgeEntries(agencyA)).hasSize(1);
        FileMaintenance.Result second = maintenance.runOnce();

        assertThat(filesData.fileExists(abandoned)).isFalse();
        assertThat(filesData.fileExists(trashed)).isFalse();
        assertThat(filesData.usedBytes(agencyA)).as("espace libere une seule fois").isZero();
        assertThat(purgeEntries(agencyA)).as("aucune seconde entree d'audit").hasSize(1);
        assertThat(second.failures()).isZero();
    }

    // ---- 2. analyses perdues

    @Test
    void aLostScanBecomesScanFailedAndCanBeRescanned() throws Exception {
        UUID lost = api.uploadOk(managerA, miscA, "perdue.pdf", FileSamples.pdf());
        UUID recent = api.uploadOk(managerA, miscA, "recente.pdf", FileSamples.pdf());
        UUID trashedPending = api.uploadOk(managerA, miscA, "corbeille.pdf", FileSamples.pdf());
        api.deleteFile(managerA, trashedPending).andExpect(status().isNoContent());
        // L'analyse n'a jamais eu lieu (tache mise en echec par la file sans rappel) : fiche PENDING ancienne
        filesData.backdateUpdatedAt(lost, Duration.ofDays(3));
        filesData.backdateUpdatedAt(trashedPending, Duration.ofDays(3));

        FileMaintenance.Result result = maintenance.runOnce();

        assertThat(result.lostScans()).isGreaterThanOrEqualTo(1);
        assertThat(filesData.statusOf(lost)).isEqualTo("SCAN_FAILED");
        assertThat(filesData.statusOf(recent)).as("recente").isEqualTo("PENDING");
        assertThat(filesData.statusOf(trashedPending)).as("a la corbeille : jamais analysee").isEqualTo("PENDING");
        // La relance remet le fichier en attente, une nouvelle tache l'analyse ; l'ancienne tache ignore le fichier
        api.rescan(managerA, lost).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PENDING"));
        runner.runNow(100);
        assertThat(api.statusOf(managerA, lost)).isEqualTo("CLEAN");
    }

    @Test
    void aPendingFileWhoseScanTaskMayStillBeAliveIsLeftAlone() throws Exception {
        UUID waiting = api.uploadOk(managerA, miscA, "en-attente.pdf", FileSamples.pdf());
        // Plus vieux que la reprise la plus courte, plus recent que la duree maximale d'une tache d'analyse
        filesData.backdateUpdatedAt(waiting, Duration.ofHours(5));

        maintenance.runOnce();

        assertThat(filesData.statusOf(waiting)).isEqualTo("PENDING");
        assertThat(maintenance.scanLostAfter()).isGreaterThan(Duration.ofHours(13)).isLessThan(Duration.ofHours(16));
    }

    // ---- 3. purge de la corbeille

    @Test
    void aFileIsPurgedAfterThirtyDaysInTheTrashAndNotBefore() throws Exception {
        UUID young = uploadAndTrash(managerA, miscA, "jeune.pdf", Duration.ofDays(29));
        UUID old = uploadAndTrash(managerA, miscA, "ancien.pdf", Duration.ofDays(31));
        String oldKey = filesData.storageKey(old);
        String youngKey = filesData.storageKey(young);
        long before = filesData.usedBytes(agencyA);
        long oldSize = FileSamples.pdf().length;
        assertThat(objectExists(agencyA, oldKey)).isTrue();

        FileMaintenance.Result result = maintenance.runOnce();

        assertThat(result.purgedFiles()).isGreaterThanOrEqualTo(1);
        assertThat(filesData.fileExists(old)).isFalse();
        assertThat(objectExists(agencyA, oldKey)).as("objet efface du stockage").isFalse();
        assertThat(filesData.usedBytes(agencyA)).as("espace libere").isEqualTo(before - oldSize);
        assertThat(filesData.fileExists(young)).isTrue();
        assertThat(objectExists(agencyA, youngKey)).isTrue();
        api.trash(managerA, "customer", customerOf(miscA)).andExpect(jsonPath("$.totalElements").value(1));
    }

    @Test
    void thePurgeIsAuditedBySystemWithoutAnyName() throws Exception {
        UUID old = uploadAndTrash(managerA, miscA, "NOM-A-NE-PAS-JOURNALISER.pdf", Duration.ofDays(31));

        maintenance.runOnce();

        var purged = purgeEntries(agencyA);
        assertThat(purged).hasSize(1);
        assertThat(purged.get(0).actorType()).isEqualTo("SYSTEM");
        assertThat(purged.get(0).actorId()).isNull();
        assertThat(purged.get(0).entityType()).isEqualTo("FILE");
        assertThat(purged.get(0).entityId()).isEqualTo(old.toString());
        assertThat(purged.get(0).details()).contains("application/pdf").doesNotContain("NOM-A-NE-PAS-JOURNALISER");
    }

    @Test
    void anInfectedFileInTheTrashIsPurgedWithoutReleasingItsSpaceTwice() throws Exception {
        FakeClamd.finding("Win.Test.Purge");
        UUID infected = api.uploadOk(managerA, miscA, "infecte.pdf", FileSamples.pdf(2000));
        runner.runNow(100);
        FakeClamd.clean();
        UUID kept = api.uploadOk(managerA, miscA, "garde.pdf", FileSamples.pdf(1000));
        runner.runNow(100);
        assertThat(filesData.statusOf(infected)).isEqualTo("INFECTED");
        // L'espace du fichier infecte a ete libere au verdict : il ne reste que le fichier sain
        assertThat(filesData.usedBytes(agencyA)).isEqualTo(1000);
        api.deleteFile(managerA, infected).andExpect(status().isNoContent());
        filesData.backdateDeletedAt(infected, Duration.ofDays(31));

        maintenance.runOnce();

        assertThat(filesData.fileExists(infected)).isFalse();
        assertThat(filesData.fileExists(kept)).isTrue();
        assertThat(filesData.usedBytes(agencyA)).as("pas de double liberation").isEqualTo(1000);
    }

    @Test
    void eachAgencyIsProcessedInItsOwnScopeAndNeverTouchesTheFilesOfAnother() throws Exception {
        UUID oldA = uploadAndTrash(managerA, miscA, "a-ancien.pdf", Duration.ofDays(40));
        UUID youngA = uploadAndTrash(managerA, miscA, "a-jeune.pdf", Duration.ofDays(2));
        UUID oldB = uploadAndTrash(managerB, miscB, "b-ancien.pdf", Duration.ofDays(40));
        UUID liveB = api.uploadOk(managerB, miscB, "b-vivant.pdf", FileSamples.pdf());
        String liveKeyB = filesData.storageKey(liveB);

        maintenance.runOnce();

        assertThat(filesData.fileExists(oldA)).isFalse();
        assertThat(filesData.fileExists(oldB)).isFalse();
        assertThat(filesData.fileExists(youngA)).isTrue();
        assertThat(filesData.fileExists(liveB)).isTrue();
        assertThat(objectExists(agencyB, liveKeyB)).isTrue();
        // Chaque entree d'audit est celle de son agence
        assertThat(purgeEntries(agencyA)).extracting(AuditTestData.Row::entityId).containsExactly(oldA.toString());
        assertThat(purgeEntries(agencyB)).extracting(AuditTestData.Row::entityId).containsExactly(oldB.toString());
        assertThat(filesData.usedBytes(agencyA)).isEqualTo(FileSamples.pdf().length);
        assertThat(filesData.usedBytes(agencyB)).isEqualTo(FileSamples.pdf().length);
    }

    // ---- plusieurs instances

    @Test
    void twoInstancesRunningTogetherNeverProcessTheSameFileTwice() throws Exception {
        List<UUID> purgeable = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            purgeable.add(uploadAndTrash(managerA, miscA, "a" + i + ".pdf", Duration.ofDays(35)));
        }
        for (int i = 0; i < 4; i++) {
            purgeable.add(uploadAndTrash(managerB, miscB, "b" + i + ".pdf", Duration.ofDays(35)));
        }
        UUID liveA = api.uploadOk(managerA, miscA, "vivant-a.pdf", FileSamples.pdf(5000));
        UUID liveB = api.uploadOk(managerB, miscB, "vivant-b.pdf", FileSamples.pdf(7000));

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<FileMaintenance.Result>> runs = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                runs.add(pool.submit(() -> {
                    start.await();
                    return maintenance.runOnce();
                }));
            }
            start.countDown();
            FileMaintenance.Result first = runs.get(0).get(120, TimeUnit.SECONDS);
            FileMaintenance.Result second = runs.get(1).get(120, TimeUnit.SECONDS);

            assertThat(first.failures() + second.failures()).isZero();
            assertThat(first.purgedFiles() + second.purgedFiles()).as("chaque fichier purge une seule fois")
                    .isGreaterThanOrEqualTo(10);
        } finally {
            pool.shutdownNow();
        }

        assertThat(purgeable).noneMatch(filesData::fileExists);
        assertThat(purgeEntries(agencyA)).as("une entree d'audit par fichier").hasSize(6);
        assertThat(purgeEntries(agencyB)).hasSize(4);
        assertThat(filesData.usedBytes(agencyA)).as("espace libere une seule fois").isEqualTo(5000);
        assertThat(filesData.usedBytes(agencyB)).isEqualTo(7000);
        assertThat(filesData.fileExists(liveA)).isTrue();
        assertThat(filesData.fileExists(liveB)).isTrue();
    }

    @Test
    void aFileLockedByAnotherInstanceIsSkippedNotWaitedForAndProcessedNextTime() throws Exception {
        UUID locked = uploadAndTrash(managerA, miscA, "verrouille.pdf", Duration.ofDays(35));
        UUID free = uploadAndTrash(managerA, miscA, "libre.pdf", Duration.ofDays(35));
        CountDownLatch rowLocked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            // Une autre instance tient le verrou de la ligne (SELECT ... FOR UPDATE) pendant tout le passage
            Future<?> holder = pool.submit(() -> TenantContext.runAsPlatform(() -> transaction.executeWithoutResult(s -> {
                entityManager.createNativeQuery("SELECT id FROM stored_file WHERE id = :id FOR UPDATE")
                        .setParameter("id", locked).getResultList();
                rowLocked.countDown();
                try {
                    release.await(60, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            })));
            assertThat(rowLocked.await(30, TimeUnit.SECONDS)).isTrue();

            // Le passage ne se bloque pas sur la ligne verrouillee : il la saute et traite l'autre fichier
            Future<FileMaintenance.Result> run = pool.submit(() -> maintenance.runOnce());
            FileMaintenance.Result result = run.get(60, TimeUnit.SECONDS);

            assertThat(result.failures()).isZero();
            assertThat(filesData.fileExists(free)).isFalse();
            assertThat(filesData.fileExists(locked)).as("verrouille par une autre instance").isTrue();

            release.countDown();
            holder.get(30, TimeUnit.SECONDS);
        } finally {
            release.countDown();
            pool.shutdownNow();
        }

        maintenance.runOnce();
        assertThat(filesData.fileExists(locked)).as("traite au passage suivant").isFalse();
        assertThat(purgeEntries(agencyA)).hasSize(2);
    }

    // ---- planification

    @Test
    void theScheduledLoopIsOffInTestsAndRunsByHandOnly() {
        assertThat(context.containsBean("fileMaintenanceScheduler")).isFalse();
        assertThat(context.getBean(FileMaintenance.class)).isNotNull();
    }

    // ---- aides

    /** Depose un PDF, l'analyse, le met a la corbeille, et vieillit sa suppression de {@code age}. */
    private UUID uploadAndTrash(JwtRequestPostProcessor token, UUID folder, String name, Duration age)
            throws Exception {
        UUID file = api.uploadOk(token, folder, name, FileSamples.pdf());
        runner.runNow(100);
        api.deleteFile(token, file).andExpect(status().isNoContent());
        filesData.backdateDeletedAt(file, age);
        return file;
    }

    private UUID customerOf(UUID folder) {
        // Le client de l'espace : retrouve par l'API de l'agence A (un seul client dans le test)
        return TenantContext.callAsPlatform(() -> transaction.execute(s -> (UUID) entityManager
                .createNativeQuery("SELECT workspace_id FROM folder WHERE id = :id").setParameter("id", folder)
                .getSingleResult()));
    }

    private List<AuditTestData.Row> purgeEntries(UUID agency) {
        return audit.entries(agency).stream().filter(e -> "FILE_PURGED".equals(e.action())).toList();
    }

    private void putObject(UUID agency, String key, byte[] content) {
        TenantContext.runAsAgency(new AgencyId(agency),
                () -> store.put(key, new ByteArrayInputStream(content), content.length));
    }

    private boolean objectExists(UUID agency, String key) {
        return TenantContext.callAsAgency(new AgencyId(agency), () -> store.exists(key));
    }
}
