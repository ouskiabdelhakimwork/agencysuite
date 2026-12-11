package ma.agencysuite.files.api;

import static ma.agencysuite.TestTokens.agency;
import static ma.agencysuite.TestTokens.agencyUser;
import static ma.agencysuite.files.FilesApi.expectProblem;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import ma.agencysuite.crm.CrmApi;
import ma.agencysuite.files.FakeClamd;
import ma.agencysuite.files.FileSamples;
import ma.agencysuite.files.FilesApi;
import ma.agencysuite.files.FilesTest;
import ma.agencysuite.files.FilesTestData;
import ma.agencysuite.files.application.TestStorageQuota;
import ma.agencysuite.iam.AuditTestData;
import ma.agencysuite.iam.IamTestData;
import ma.agencysuite.iam.domain.UserStatus;
import ma.agencysuite.platform.PlatformTestData;
import ma.agencysuite.shared.tasks.TaskRunnerAccess;
import ma.agencysuite.shared.tenant.AgencyId;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Gestion des fichiers (etape 6, lot 2b) : renommer (extension coherente avec le type detecte), deplacer (sensibilite,
 * meme espace), corbeille (auteur, gerant, tiers refuse), restauration (dossier d'origine, conflit de nom, dossier
 * indique dans la reponse), quota qui compte la corbeille, fichier en corbeille ni telechargeable ni analysable, fiche
 * archivee, audit. Roles : gerant ({@code files.manage}, {@code identity.read}), commerciaux ({@code identity.read}),
 * comptable (ni l'un ni l'autre).
 */
@FilesTest
@TestPropertySource(properties = "agencysuite.files.scan-max-attempts=2")
class FileManagementApiTest {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private PlatformTestData data;
    @Autowired
    private IamTestData iam;
    @Autowired
    private FilesTestData filesData;
    @Autowired
    private AuditTestData audit;
    @Autowired
    private TaskRunnerAccess runner;

    private final String suffix = PlatformTestData.randomSuffix();
    private FilesApi api;
    private UUID agencyId;
    private UUID customerId;
    private UUID misc;
    private UUID contracts;
    private UUID identity;
    private JwtRequestPostProcessor manager;
    private JwtRequestPostProcessor sales;
    private JwtRequestPostProcessor otherSales;
    private JwtRequestPostProcessor accountant;

    @BeforeEach
    void createAgencyUsersAndSpace() throws Exception {
        FakeClamd.clean();
        api = new FilesApi(mvc);
        agencyId = data.createAgency("ffile-" + suffix);
        data.subscribe(agencyId, "STARTER");
        manager = agency(agencyId);
        sales = agencyUser(agencyId, iam.createUser(agencyId, UserStatus.ACTIVE, "SALES"));
        otherSales = agencyUser(agencyId, iam.createUser(agencyId, UserStatus.ACTIVE, "SALES"));
        accountant = agencyUser(agencyId, iam.createUser(agencyId, UserStatus.ACTIVE, "ACCOUNTANT"));
        customerId = new CrmApi(mvc).createOk(manager, CrmApi.individual("Client Fichiers " + suffix));
        misc = api.folderId(manager, "customer", customerId, "MISC");
        contracts = api.folderId(manager, "customer", customerId, "CONTRACTS");
        identity = api.folderId(manager, "customer", customerId, "IDENTITY");
    }

    @AfterEach
    void cleanUp() {
        FakeClamd.clean();
        TestStorageQuota.clear(new AgencyId(agencyId));
        data.deleteAgenciesWithSuffix(suffix);
    }

    // ---- renommer

    @Test
    void renamingKeepsTheExtensionConsistentWithTheDetectedType() throws Exception {
        UUID pdf = api.uploadOk(sales, misc, "contrat.pdf", FileSamples.pdf());

        api.renameFile(otherSales, pdf, "contrat-signe.pdf").andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("contrat-signe.pdf"));
        expectProblem(api.renameFile(sales, pdf, "contrat.docx"), 415, "file-type-rejected")
                .andExpect(jsonPath("$.reason").value("EXTENSION_MISMATCH"));
        expectProblem(api.renameFile(sales, pdf, "sans-extension"), 415, "file-type-rejected");
        assertThat(filesData.nameOf(pdf)).isEqualTo("contrat-signe.pdf");
    }

    @Test
    void aTextFileMayBecomeACsvAndTheInvalidNamesAreRefused() throws Exception {
        UUID text = api.uploadOk(sales, misc, "liste.txt", FileSamples.text());

        api.renameFile(sales, text, "liste.csv").andExpect(status().isOk());
        for (String bad : new String[] {"a/b.csv", "a\\b.csv", "   ", "x".repeat(256) + ".csv"}) {
            expectProblem(api.renameFile(sales, text, bad), 400, "invalid-file-name");
        }
        // Meme nom : sans effet
        api.renameFile(sales, text, "liste.csv").andExpect(status().isOk());
        assertThat(audit.entries(agencyId)).filteredOn(e -> "FILE_RENAMED".equals(e.action())).hasSize(1);
    }

    // ---- deplacer

    @Test
    void anyUserWhoSeesAFileMovesItBetweenFoldersOfTheSameSpace() throws Exception {
        UUID file = api.uploadOk(sales, misc, "a.pdf", FileSamples.pdf());

        api.moveFile(otherSales, file, contracts).andExpect(status().isOk())
                .andExpect(jsonPath("$.folderId").value(contracts.toString()))
                .andExpect(jsonPath("$.sensitive").value(false));
        assertThat(filesData.folderOf(file)).isEqualTo(contracts);
        // Meme dossier : sans effet
        api.moveFile(sales, file, contracts).andExpect(status().isOk());
        assertThat(audit.entries(agencyId)).filteredOn(e -> "FILE_MOVED".equals(e.action())).hasSize(1)
                .allSatisfy(e -> assertThat(e.details()).contains("\"from\": \"" + misc + "\"")
                        .contains("\"to\": \"" + contracts + "\"").contains("\"sensitive\": false"));
    }

    @Test
    void aFileEnteringASensitiveFolderBecomesSensitiveAndNeverLeavesIt() throws Exception {
        UUID file = api.uploadOk(sales, misc, "piece.pdf", FileSamples.pdf());

        // Sans identity.read, le dossier Identite est introuvable : le deplacement demande la permission
        expectProblem(api.moveFile(accountant, file, identity), 404, "not-found");
        api.moveFile(sales, file, identity).andExpect(status().isOk()).andExpect(jsonPath("$.sensitive").value(true));
        assertThat(filesData.isSensitive(file)).isTrue();
        expectProblem(api.get(accountant, file), 404, "not-found");
        assertThat(audit.entries(agencyId)).filteredOn(e -> "FILE_MOVED".equals(e.action()))
                .allSatisfy(e -> assertThat(e.details()).contains("\"sensitive\": true"));

        // Il ne sort pas de l'arborescence sensible, mais circule dedans
        expectProblem(api.moveFile(sales, file, misc), 409, "sensitive-move-refused");
        UUID inner = api.createFolderOk(sales, identity, "Sous-dossier sensible");
        api.moveFile(sales, file, inner).andExpect(status().isOk());
        assertThat(filesData.folderOf(file)).isEqualTo(inner);
    }

    @Test
    void aFileCannotBeMovedToAnotherSpaceOrAnUnknownFolder() throws Exception {
        UUID other = new CrmApi(mvc).createOk(manager, CrmApi.individual("Autre Client " + suffix));
        UUID otherMisc = api.folderId(manager, "customer", other, "MISC");
        UUID file = api.uploadOk(sales, misc, "a.pdf", FileSamples.pdf());

        expectProblem(api.moveFile(sales, file, otherMisc), 409, "move-other-workspace");
        expectProblem(api.moveFile(sales, file, UUID.randomUUID()), 404, "not-found");
        expectProblem(api.moveFile(sales, UUID.randomUUID(), misc), 404, "not-found");
        assertThat(filesData.folderOf(file)).isEqualTo(misc);
    }

    // ---- corbeille

    @Test
    void theAuthorAndTheManagerDeleteButAnotherUserMayNot() throws Exception {
        UUID mine = api.uploadOk(sales, misc, "mien.pdf", FileSamples.pdf());
        UUID someoneElses = api.uploadOk(sales, misc, "autre.pdf", FileSamples.pdf());

        api.deleteFile(sales, mine).andExpect(status().isNoContent());
        expectProblem(api.deleteFile(otherSales, someoneElses), 403, "permission-denied")
                .andExpect(jsonPath("$.permission").value("files.manage"));
        expectProblem(api.deleteFile(accountant, someoneElses), 403, "permission-denied");
        api.deleteFile(manager, someoneElses).andExpect(status().isNoContent());

        // Deja a la corbeille : introuvable
        expectProblem(api.deleteFile(manager, mine), 404, "not-found");
    }

    @Test
    void aTrashedFileVanishesFromListsAndCanNeitherBeReadNorDownloadedNorRescanned() throws Exception {
        UUID file = api.uploadOk(sales, misc, "poubelle.pdf", FileSamples.pdf());
        runner.runNow(100);
        api.content(sales, file).andExpect(status().isOk());

        api.deleteFile(sales, file).andExpect(status().isNoContent());

        api.list(sales, misc).andExpect(jsonPath("$.totalElements").value(0));
        expectProblem(api.get(sales, file), 404, "not-found");
        expectProblem(api.content(sales, file), 404, "not-found");
        expectProblem(api.rescan(manager, file), 404, "not-found");
        expectProblem(api.renameFile(sales, file, "x.pdf"), 404, "not-found");
        expectProblem(api.moveFile(sales, file, contracts), 404, "not-found");
    }

    @Test
    void theTrashOfASpaceListsItsFilesAndHidesTheSensitiveOnesWithoutIdentityRead() throws Exception {
        UUID ordinary = api.uploadOk(sales, misc, "ordinaire.pdf", FileSamples.pdf());
        UUID sensitive = api.uploadOk(sales, identity, "sensible.pdf", FileSamples.pdf());
        UUID kept = api.uploadOk(sales, misc, "garde.pdf", FileSamples.pdf());
        api.deleteFile(sales, ordinary).andExpect(status().isNoContent());
        api.deleteFile(sales, sensitive).andExpect(status().isNoContent());

        api.trash(sales, "customer", customerId).andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.items[0].deletedAt").isNotEmpty())
                .andExpect(jsonPath("$.items[0].deletedBy").isNotEmpty());
        api.trash(accountant, "customer", customerId).andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.items[0].id").value(ordinary.toString()));
        // Un fichier qui n'est pas a la corbeille n'y est pas, et la corbeille d'un autre espace est vide
        api.trash(manager, "customer", customerId).andExpect(jsonPath("$.items[?(@.id=='" + kept + "')]").isEmpty());
        UUID other = new CrmApi(mvc).createOk(manager, CrmApi.individual("Autre Client " + suffix));
        api.trash(manager, "customer", other).andExpect(jsonPath("$.totalElements").value(0));
        api.internalTrash(manager).andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(0));
        expectProblem(api.trash(manager, "customer", UUID.randomUUID()), 404, "not-found");
        expectProblem(api.trash(manager, "autre", customerId), 404, "not-found");
    }

    @Test
    void theInternalSpaceHasItsOwnTrash() throws Exception {
        UUID agencyFolder = api.internalFolderId(manager, "AGENCY");
        UUID file = api.uploadOk(manager, agencyFolder, "interne.pdf", FileSamples.pdf());
        api.deleteFile(manager, file).andExpect(status().isNoContent());

        api.internalTrash(manager).andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.items[0].id").value(file.toString()));
        api.trash(manager, "customer", customerId).andExpect(jsonPath("$.totalElements").value(0));
    }

    // ---- restauration

    @Test
    void aRestoredFileIsBackInItsFolderAndTheResponseSaysWhere() throws Exception {
        UUID folder = api.createFolderOk(sales, contracts, "Origine");
        UUID file = api.uploadOk(sales, folder, "rapport.pdf", FileSamples.pdf());
        api.deleteFile(sales, file).andExpect(status().isNoContent());

        api.restoreFile(sales, file).andExpect(status().isOk())
                .andExpect(jsonPath("$.file.id").value(file.toString()))
                .andExpect(jsonPath("$.file.deletedAt").doesNotExist())
                .andExpect(jsonPath("$.file.name").value("rapport.pdf"))
                .andExpect(jsonPath("$.folder.id").value(folder.toString()))
                .andExpect(jsonPath("$.folder.systemKey").doesNotExist())
                .andExpect(jsonPath("$.renamed").value(false));
        api.list(sales, folder).andExpect(jsonPath("$.totalElements").value(1));
        assertThat(audit.entries(agencyId)).filteredOn(e -> "FILE_RESTORED".equals(e.action())).hasSize(1)
                .allSatisfy(e -> assertThat(e.details()).contains("\"folder\": \"" + folder + "\"")
                        .contains("\"renamed\": false"));
    }

    @Test
    void aNameConflictOnRestorationGetsANumberedSuffixBeforeTheExtension() throws Exception {
        UUID first = api.uploadOk(sales, misc, "rapport.pdf", FileSamples.pdf());
        api.deleteFile(sales, first).andExpect(status().isNoContent());
        UUID second = api.uploadOk(sales, misc, "rapport.pdf", FileSamples.pdf());
        UUID third = api.uploadOk(sales, misc, "rapport.pdf", FileSamples.pdf());
        api.deleteFile(sales, third).andExpect(status().isNoContent());

        api.restoreFile(sales, first).andExpect(status().isOk())
                .andExpect(jsonPath("$.file.name").value("rapport (2).pdf")).andExpect(jsonPath("$.renamed").value(true));
        api.restoreFile(sales, third).andExpect(status().isOk())
                .andExpect(jsonPath("$.file.name").value("rapport (3).pdf"));
        assertThat(filesData.nameOf(second)).isEqualTo("rapport.pdf");
        assertThat(audit.entries(agencyId)).filteredOn(e -> "FILE_RESTORED".equals(e.action()))
                .anySatisfy(e -> assertThat(e.details()).contains("\"renamed\": true"));
    }

    @Test
    void onlyTheAuthorOrTheManagerRestoresAndOnlyWhatIsInTheTrash() throws Exception {
        UUID file = api.uploadOk(sales, misc, "a.pdf", FileSamples.pdf());
        expectProblem(api.restoreFile(sales, file), 404, "not-found");
        api.deleteFile(sales, file).andExpect(status().isNoContent());

        expectProblem(api.restoreFile(otherSales, file), 403, "permission-denied");
        api.restoreFile(manager, file).andExpect(status().isOk());
        expectProblem(api.restoreFile(manager, UUID.randomUUID()), 404, "not-found");
    }

    @Test
    void aSensitiveFileInTheTrashIsInvisibleWithoutIdentityRead() throws Exception {
        UUID file = api.uploadOk(sales, identity, "piece.pdf", FileSamples.pdf());
        api.deleteFile(sales, file).andExpect(status().isNoContent());

        expectProblem(api.restoreFile(accountant, file), 404, "not-found");
        api.restoreFile(sales, file).andExpect(status().isOk());
    }

    @Test
    void aFileWaitingForItsScanIsNotScannedInTheTrashAndIsScannedAgainOnceRestored() throws Exception {
        UUID file = api.uploadOk(sales, misc, "attente.pdf", FileSamples.pdf());
        api.deleteFile(sales, file).andExpect(status().isNoContent());

        // La tache d'analyse s'execute mais ignore le fichier de la corbeille
        runner.runNow(100);
        assertThat(filesData.statusOf(file)).isEqualTo("PENDING");

        api.restoreFile(sales, file).andExpect(status().isOk());
        assertThat(filesData.scanTasks(file)).hasSize(2);
        runner.runNow(100);
        assertThat(api.statusOf(sales, file)).isEqualTo("CLEAN");
        api.content(sales, file).andExpect(status().isOk());
    }

    // ---- quota

    @Test
    void theTrashStillCountsInTheQuotaAndTheUsageEndpointSaysSo() throws Exception {
        byte[] content = FileSamples.pdf(3000);
        UUID file = api.uploadOk(sales, misc, "volumineux.pdf", content);
        api.usage(sales).andExpect(status().isOk()).andExpect(jsonPath("$.usedBytes").value(3000))
                .andExpect(jsonPath("$.quotaBytes").isNumber())
                // 25MB de Spring est un « mebioctet » : 25 x 1024 x 1024 (25 Mio)
                .andExpect(jsonPath("$.maxFileBytes").value(26_214_400));

        api.deleteFile(sales, file).andExpect(status().isNoContent());
        api.usage(sales).andExpect(jsonPath("$.usedBytes").value(3000));

        // Quota juste egal a l'espace utilise : plus aucun depot, la corbeille compte
        TestStorageQuota.set(new AgencyId(agencyId), 3000);
        expectProblem(api.upload(sales, misc, "autre.pdf", FileSamples.pdf()), 413, "storage-quota-exceeded");
        api.usage(sales).andExpect(jsonPath("$.quotaBytes").value(3000));
    }

    @Test
    void theUsageOfAnAgencyWithNoFileIsZero() throws Exception {
        api.usage(manager).andExpect(status().isOk()).andExpect(jsonPath("$.usedBytes").value(0));
    }

    // ---- fiche archivee

    @Test
    void anArchivedRecordRefusesRenamingMovingDeletingAndRestoring() throws Exception {
        UUID file = api.uploadOk(sales, misc, "avant.pdf", FileSamples.pdf());
        UUID trashed = api.uploadOk(sales, misc, "corbeille.pdf", FileSamples.pdf());
        api.deleteFile(sales, trashed).andExpect(status().isNoContent());
        new CrmApi(mvc).archive(manager, customerId).andExpect(status().isOk());

        expectProblem(api.renameFile(sales, file, "apres.pdf"), 409, "workspace-archived");
        expectProblem(api.moveFile(sales, file, contracts), 409, "workspace-archived");
        expectProblem(api.deleteFile(sales, file), 409, "workspace-archived");
        expectProblem(api.restoreFile(sales, trashed), 409, "workspace-archived");
        // Lecture et corbeille consultables
        api.get(sales, file).andExpect(status().isOk());
        api.trash(sales, "customer", customerId).andExpect(jsonPath("$.totalElements").value(1));
    }

    // ---- audit

    @Test
    void renamingMovingDeletingRestoringAndRescanningAreAuditedWithoutAnyName() throws Exception {
        String secret = "NOM-FICHIER-SECRET";
        UUID file = api.uploadOk(sales, misc, secret + ".pdf", FileSamples.pdf());
        api.renameFile(sales, file, secret + "-2.pdf").andExpect(status().isOk());
        api.moveFile(sales, file, contracts).andExpect(status().isOk());
        api.deleteFile(sales, file).andExpect(status().isNoContent());
        api.restoreFile(sales, file).andExpect(status().isOk());
        // Analyse impossible jusqu'a SCAN_FAILED (2 tentatives), puis relance
        FakeClamd.down();
        runner.runNow(100);
        filesData.makeTasksReady(agencyId);
        runner.runNow(100);
        assertThat(filesData.statusOf(file)).isEqualTo("SCAN_FAILED");
        FakeClamd.clean();
        api.rescan(sales, file).andExpect(status().isOk());

        var actions = audit.entries(agencyId).stream().filter(e -> e.entityId() != null
                && e.entityId().equals(file.toString())).toList();
        assertThat(actions).extracting(AuditTestData.Row::action).contains("FILE_UPLOADED", "FILE_RENAMED",
                "FILE_MOVED", "FILE_DELETED", "FILE_RESTORED", "FILE_RESCAN_REQUESTED");
        assertThat(actions).allSatisfy(e -> assertThat(e.details()).doesNotContain(secret));
        assertThat(actions).filteredOn(e -> !"FILE_UPLOADED".equals(e.action()))
                .allSatisfy(e -> assertThat(e.actorType()).isIn("AGENCY_USER", "SYSTEM"));
    }
}
