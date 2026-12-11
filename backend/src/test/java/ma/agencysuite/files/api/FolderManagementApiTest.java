package ma.agencysuite.files.api;

import static ma.agencysuite.TestTokens.agency;
import static ma.agencysuite.TestTokens.agencyUser;
import static ma.agencysuite.files.FilesApi.expectProblem;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import ma.agencysuite.ResponseEcho;
import ma.agencysuite.crm.CrmApi;
import ma.agencysuite.files.FakeClamd;
import ma.agencysuite.files.FileSamples;
import ma.agencysuite.files.FilesApi;
import ma.agencysuite.files.FilesTest;
import ma.agencysuite.files.FilesTestData;
import ma.agencysuite.iam.AuditTestData;
import ma.agencysuite.iam.IamTestData;
import ma.agencysuite.iam.domain.UserStatus;
import ma.agencysuite.platform.PlatformTestData;
import ma.agencysuite.shared.tasks.TaskRunnerAccess;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Dossiers des utilisateurs (etape 6, lot 2b) : creation, renommage, deplacement, suppression ; profondeur, cycles,
 * doublons, noms reserves, dossiers types intouchables, sensibilite heritee, fiche archivee, concurrence. Roles :
 * gerant (tout), commercial ({@code identity.read}), comptable (pas {@code identity.read}).
 */
@FilesTest
class FolderManagementApiTest {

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
    private JwtRequestPostProcessor accountant;

    @BeforeEach
    void createAgencyUsersAndSpace() throws Exception {
        FakeClamd.clean();
        api = new FilesApi(mvc);
        agencyId = data.createAgency("ffold-" + suffix);
        data.subscribe(agencyId, "STARTER");
        manager = agency(agencyId);
        sales = agencyUser(agencyId, iam.createUser(agencyId, UserStatus.ACTIVE, "SALES"));
        accountant = agencyUser(agencyId, iam.createUser(agencyId, UserStatus.ACTIVE, "ACCOUNTANT"));
        customerId = new CrmApi(mvc).createOk(manager, CrmApi.individual("Client Dossiers " + suffix));
        misc = api.folderId(manager, "customer", customerId, "MISC");
        contracts = api.folderId(manager, "customer", customerId, "CONTRACTS");
        identity = api.folderId(manager, "customer", customerId, "IDENTITY");
    }

    @AfterEach
    void cleanUp() {
        FakeClamd.clean();
        data.deleteAgenciesWithSuffix(suffix);
    }

    // ---- creer, renommer, deplacer, supprimer

    @Test
    void aUserCreatesRenamesMovesAndDeletesAFolder() throws Exception {
        String created = api.createFolder(sales, misc, "Visas 2027").andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value("Visas 2027"))
                .andExpect(jsonPath("$.parentId").value(misc.toString()))
                .andExpect(jsonPath("$.systemKey").doesNotExist())
                .andExpect(jsonPath("$.sensitive").value(false))
                .andReturn().getResponse().getContentAsString();
        UUID folder = UUID.fromString(JsonPath.read(created, "$.id"));

        api.renameFolder(sales, folder, "Visas 2028").andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Visas 2028"));
        api.moveFolder(sales, folder, contracts).andExpect(status().isOk())
                .andExpect(jsonPath("$.parentId").value(contracts.toString()));
        api.workspace(sales, "customer", customerId).andExpect(jsonPath("$[?(@.id=='" + folder + "')].name")
                .value("Visas 2028"));

        api.deleteFolder(sales, folder).andExpect(status().isNoContent());
        api.workspace(sales, "customer", customerId).andExpect(jsonPath("$[?(@.id=='" + folder + "')]").isEmpty());
    }

    @Test
    void aFolderIsCreatedAtTheRootOfACustomerAndOfTheInternalSpace() throws Exception {
        api.createRootFolder(sales, "customer", customerId, "Dossier du client").andExpect(status().isCreated())
                .andExpect(jsonPath("$.parentId").doesNotExist());
        api.createInternalRootFolder(manager, "Procedures").andExpect(status().isCreated())
                .andExpect(jsonPath("$.parentId").doesNotExist());
        api.createRootFolder(sales, "traveler", UUID.randomUUID(), "x").andExpect(status().isNotFound());
        api.createRootFolder(sales, "autre", customerId, "x").andExpect(status().isNotFound());
    }

    @Test
    void theInternalSpaceTreeIsCreatedBeforeTheFirstRootFolder() throws Exception {
        // Premiere ouverture de l'espace interne = la creation d'un dossier : l'arborescence type existe ensuite
        api.createInternalRootFolder(manager, "Premier").andExpect(status().isCreated());

        api.internalFolders(manager).andExpect(jsonPath("$.length()").value(4))
                .andExpect(jsonPath("$[?(@.systemKey=='AGENCY')]").isNotEmpty());
    }

    @Test
    void movingToTheRootOfTheSpaceWorks() throws Exception {
        UUID folder = api.createFolderOk(sales, misc, "A la racine bientot");

        api.moveFolder(sales, folder, null).andExpect(status().isOk()).andExpect(jsonPath("$.parentId").doesNotExist());
    }

    // ---- dossiers types intouchables

    @Test
    void standardFoldersCanBeNeitherRenamedNorMovedNorDeleted() throws Exception {
        expectProblem(api.renameFolder(manager, misc, "Autre nom"), 409, "system-folder-locked");
        expectProblem(api.moveFolder(manager, misc, contracts), 409, "system-folder-locked");
        expectProblem(api.moveFolder(manager, misc, null), 409, "system-folder-locked");
        expectProblem(api.deleteFolder(manager, misc), 409, "system-folder-locked");
        expectProblem(api.deleteFolder(sales, identity), 409, "system-folder-locked");
    }

    // ---- noms

    @Test
    void aRootFolderCannotTakeTheKeyOfAStandardFolder() throws Exception {
        expectProblem(api.createRootFolder(sales, "customer", customerId, "MISC"), 409, "folder-name-reserved");
        expectProblem(api.createRootFolder(sales, "customer", customerId, "misc"), 409, "folder-name-reserved");
        expectProblem(api.createRootFolder(sales, "customer", customerId, "Contracts"), 409, "folder-name-reserved");
        expectProblem(api.createInternalRootFolder(manager, "templates"), 409, "folder-name-reserved");
        // Hors de la racine, et pour un autre espace, le nom est libre
        api.createFolder(sales, misc, "MISC").andExpect(status().isCreated());
        api.createRootFolder(sales, "customer", customerId, "Divers perso").andExpect(status().isCreated());
    }

    @Test
    void renamingOrMovingToTheRootCannotTakeAReservedNameEither() throws Exception {
        UUID root = api.createRootFolderOk(sales, "customer", customerId, "Racine");
        expectProblem(api.renameFolder(sales, root, "Invoices"), 409, "folder-name-reserved");
        UUID inside = api.createFolderOk(sales, misc, "Visas");
        // « Visas » n'est pas une cle de dossier type d'un client (CONTRACTS, INVOICES, MISC, IDENTITY) : accepte
        api.moveFolder(sales, inside, null).andExpect(status().isOk());
        UUID reservedInside = api.createFolderOk(sales, misc, "INVOICES");
        expectProblem(api.moveFolder(sales, reservedInside, null), 409, "folder-name-reserved");
    }

    @Test
    void twoSiblingsCannotShareAName() throws Exception {
        UUID first = api.createFolderOk(sales, misc, "Copie");
        expectProblem(api.createFolder(sales, misc, "Copie"), 409, "folder-name-taken");
        UUID other = api.createFolderOk(sales, misc, "Autre");
        expectProblem(api.renameFolder(sales, other, "Copie"), 409, "folder-name-taken");
        // Le meme nom sous un autre parent est permis, et un deplacement qui creerait un doublon est refuse
        UUID elsewhere = api.createFolderOk(sales, contracts, "Copie");
        expectProblem(api.moveFolder(sales, elsewhere, misc), 409, "folder-name-taken");
        assertThat(first).isNotEqualTo(elsewhere);
        // Renommer un dossier avec son nom actuel ne change rien (ni erreur, ni audit)
        api.renameFolder(sales, first, "Copie").andExpect(status().isOk());
    }

    @Test
    void invalidNamesAreRefusedWithoutEchoingThem() throws Exception {
        String longName = "n".repeat(256);
        for (String bad : new String[] {"   ", "a/b", "a\\b", "ligne\nbreak", longName}) {
            String body = api.createFolder(sales, misc, bad).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.type").value("urn:agencysuite:problem:invalid-folder-name"))
                    .andReturn().getResponse().getContentAsString();
            ResponseEcho.assertNotEchoed(body, "a/b", "a\\b", "break", longName);
        }
        // Champ absent : erreur de saisie standard
        String missing = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .post(FilesApi.FILES + "/folders/" + misc + "/folders").with(sales)
                .contentType(org.springframework.http.MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("urn:agencysuite:problem:validation-failed"))
                .andReturn().getResponse().getContentAsString();
        assertThat(missing).contains("name");
    }

    // ---- profondeur et cycles

    @Test
    void foldersCannotBeNestedMoreThanFiveLevelsDeep() throws Exception {
        UUID level2 = api.createFolderOk(sales, misc, "n2");
        UUID level3 = api.createFolderOk(sales, level2, "n3");
        UUID level4 = api.createFolderOk(sales, level3, "n4");
        UUID level5 = api.createFolderOk(sales, level4, "n5");

        expectProblem(api.createFolder(sales, level5, "n6"), 409, "folder-too-deep");
    }

    @Test
    void movingASubtreeTooDeepIsRefusedAndMovingItWhereItFitsWorks() throws Exception {
        UUID top = api.createFolderOk(sales, contracts, "a");
        api.createFolderOk(sales, top, "b");
        UUID x2 = api.createFolderOk(sales, misc, "x2");
        UUID x3 = api.createFolderOk(sales, x2, "x3");
        UUID x4 = api.createFolderOk(sales, x3, "x4");

        // a (hauteur 2) sous x4 (profondeur 4) : a serait a 5 et b a 6
        expectProblem(api.moveFolder(sales, top, x4), 409, "folder-too-deep");
        // sous x3 (profondeur 3) : a a 4 et b a 5
        api.moveFolder(sales, top, x3).andExpect(status().isOk());
    }

    @Test
    void aFolderCannotBecomeItsOwnDescendant() throws Exception {
        UUID parent = api.createFolderOk(sales, misc, "parent");
        UUID child = api.createFolderOk(sales, parent, "enfant");
        UUID grandChild = api.createFolderOk(sales, child, "petit-enfant");

        expectProblem(api.moveFolder(sales, parent, parent), 409, "folder-cycle");
        expectProblem(api.moveFolder(sales, parent, child), 409, "folder-cycle");
        expectProblem(api.moveFolder(sales, parent, grandChild), 409, "folder-cycle");
    }

    @Test
    void aFolderCannotBeMovedToAnotherSpace() throws Exception {
        UUID other = new CrmApi(mvc).createOk(manager, CrmApi.individual("Autre Client " + suffix));
        UUID otherMisc = api.folderId(manager, "customer", other, "MISC");
        UUID folder = api.createFolderOk(sales, misc, "Voyageur");

        expectProblem(api.moveFolder(sales, folder, otherMisc), 409, "move-other-workspace");
        api.internalFolders(manager).andExpect(status().isOk());
        UUID internalAgency = api.internalFolderId(manager, "AGENCY");
        expectProblem(api.moveFolder(sales, folder, internalAgency), 409, "move-other-workspace");
    }

    // ---- sensibilite

    @Test
    void aFolderCreatedInASensitiveFolderIsSensitiveAndInvisibleWithoutIdentityRead() throws Exception {
        UUID inner = createSensitive("Pieces du client");

        assertThat(filesData.isFolderSensitive(inner)).isTrue();
        api.workspace(accountant, "customer", customerId).andExpect(jsonPath("$[?(@.id=='" + inner + "')]").isEmpty());
        expectProblem(api.createFolder(accountant, identity, "intrus"), 404, "not-found");
        expectProblem(api.createFolder(accountant, inner, "intrus"), 404, "not-found");
        expectProblem(api.renameFolder(accountant, inner, "intrus"), 404, "not-found");
        expectProblem(api.deleteFolder(accountant, inner), 404, "not-found");
    }

    @Test
    void aSensitiveFolderNeverLeavesTheSensitiveTree() throws Exception {
        UUID inner = createSensitive("Pieces");
        UUID deeper = api.createFolderOk(sales, identity, "Autre");

        expectProblem(api.moveFolder(sales, inner, misc), 409, "sensitive-move-refused");
        expectProblem(api.moveFolder(sales, inner, null), 409, "sensitive-move-refused");
        // Dans l'arborescence sensible, c'est permis
        api.moveFolder(sales, inner, deeper).andExpect(status().isOk());
        assertThat(filesData.isFolderSensitive(inner)).isTrue();
    }

    @Test
    void aFolderEnteringTheSensitiveTreeBecomesSensitiveWithEverythingInside() throws Exception {
        FakeClamd.clean();
        UUID folder = api.createFolderOk(sales, misc, "A proteger");
        UUID child = api.createFolderOk(sales, folder, "Sous-dossier");
        UUID file = api.uploadOk(sales, child, "scan.pdf", FileSamples.pdf());
        runner.runNow(100);
        assertThat(filesData.isSensitive(file)).isFalse();
        api.get(accountant, file).andExpect(status().isOk());

        // Sans identity.read, le dossier d'arrivee est introuvable : le deplacement demande la permission
        expectProblem(api.moveFolder(accountant, folder, identity), 404, "not-found");
        api.moveFolder(sales, folder, identity).andExpect(status().isOk());

        assertThat(filesData.isFolderSensitive(folder)).isTrue();
        assertThat(filesData.isFolderSensitive(child)).isTrue();
        assertThat(filesData.isSensitive(file)).isTrue();
        expectProblem(api.get(accountant, file), 404, "not-found");
        api.get(sales, file).andExpect(status().isOk()).andExpect(jsonPath("$.sensitive").value(true));
        assertThat(audit.entries(agencyId)).filteredOn(e -> "FOLDER_MOVED".equals(e.action()))
                .anySatisfy(e -> assertThat(e.details()).contains("\"sensitive\": true"));
    }

    // ---- suppression

    @Test
    void aFolderWithASubfolderOrAFileCannotBeDeleted() throws Exception {
        UUID folder = api.createFolderOk(sales, misc, "Plein");
        UUID sub = api.createFolderOk(sales, folder, "Sous");
        expectProblem(api.deleteFolder(sales, folder), 409, "folder-not-empty");
        api.deleteFolder(sales, sub).andExpect(status().isNoContent());

        UUID file = api.uploadOk(sales, folder, "x.pdf", FileSamples.pdf());
        expectProblem(api.deleteFolder(sales, folder), 409, "folder-not-empty");
        api.deleteFile(manager, file).andExpect(status().isNoContent());
        // Le fichier est a la corbeille : le dossier peut etre supprime, le fichier est rattache a Divers
        api.deleteFolder(sales, folder).andExpect(status().isNoContent());

        assertThat(filesData.folderOf(file)).isEqualTo(misc);
        assertThat(filesData.countFilesWithStatus(agencyId, "PENDING")).isEqualTo(1);
    }

    @Test
    void trashedFilesOfADeletedFolderAreAttachedToMiscAndTheAuditKeepsTheCount() throws Exception {
        UUID folder = api.createFolderOk(sales, contracts, "A supprimer");
        UUID first = api.uploadOk(sales, folder, "un.pdf", FileSamples.pdf());
        UUID second = api.uploadOk(sales, folder, "deux.pdf", FileSamples.pdf());
        api.deleteFile(sales, first).andExpect(status().isNoContent());
        api.deleteFile(sales, second).andExpect(status().isNoContent());

        api.deleteFolder(sales, folder).andExpect(status().isNoContent());

        assertThat(filesData.folderOf(first)).isEqualTo(misc);
        assertThat(filesData.folderOf(second)).isEqualTo(misc);
        var deleted = audit.entries(agencyId).stream().filter(e -> "FOLDER_DELETED".equals(e.action())).toList();
        assertThat(deleted).hasSize(1);
        assertThat(deleted.get(0).entityId()).isEqualTo(folder.toString());
        assertThat(deleted.get(0).details()).contains("\"trashedFilesReassigned\": 2")
                .contains("\"reassignedTo\": \"" + misc + "\"").doesNotContain("A supprimer");
        // Et la restauration le dit
        api.restoreFile(sales, first).andExpect(status().isOk())
                .andExpect(jsonPath("$.folder.id").value(misc.toString()))
                .andExpect(jsonPath("$.folder.systemKey").value("MISC"))
                .andExpect(jsonPath("$.file.folderId").value(misc.toString()));
    }

    @Test
    void trashedSensitiveFilesOfADeletedSensitiveFolderGoToIdentity() throws Exception {
        UUID inner = createSensitive("Pieces fictives");
        UUID file = api.uploadOk(sales, inner, "piece.pdf", FileSamples.pdf());
        api.deleteFile(sales, file).andExpect(status().isNoContent());

        api.deleteFolder(sales, inner).andExpect(status().isNoContent());

        assertThat(filesData.folderOf(file)).isEqualTo(identity);
        assertThat(filesData.isSensitive(file)).isTrue();
        api.restoreFile(sales, file).andExpect(status().isOk()).andExpect(jsonPath("$.folder.systemKey")
                .value("IDENTITY"));
        assertThat(audit.entries(agencyId)).filteredOn(e -> "FOLDER_DELETED".equals(e.action()))
                .anySatisfy(e -> assertThat(e.details()).contains("\"reassignedTo\": \"" + identity + "\""));
    }

    // ---- fiche archivee

    @Test
    void anArchivedRecordRefusesEveryFolderChangeButStaysReadable() throws Exception {
        UUID folder = api.createFolderOk(sales, misc, "Avant archivage");
        UUID target = api.createFolderOk(sales, contracts, "Cible");
        new CrmApi(mvc).archive(manager, customerId).andExpect(status().isOk());

        expectProblem(api.createFolder(sales, misc, "Apres"), 409, "workspace-archived");
        expectProblem(api.createRootFolder(sales, "customer", customerId, "Racine"), 409, "workspace-archived");
        expectProblem(api.renameFolder(sales, folder, "Renomme"), 409, "workspace-archived");
        expectProblem(api.moveFolder(sales, folder, target), 409, "workspace-archived");
        expectProblem(api.deleteFolder(sales, folder), 409, "workspace-archived");
        api.workspace(sales, "customer", customerId).andExpect(status().isOk());
    }

    // ---- inconnus et audit

    @Test
    void unknownFoldersAreNotFound() throws Exception {
        UUID unknown = UUID.randomUUID();
        expectProblem(api.createFolder(sales, unknown, "x"), 404, "not-found");
        expectProblem(api.renameFolder(sales, unknown, "x"), 404, "not-found");
        expectProblem(api.moveFolder(sales, unknown, misc), 404, "not-found");
        expectProblem(api.deleteFolder(sales, unknown), 404, "not-found");
        UUID folder = api.createFolderOk(sales, misc, "Existe");
        expectProblem(api.moveFolder(sales, folder, unknown), 404, "not-found");
    }

    @Test
    void everyChangeIsAuditedWithIdentifiersAndCodesButNeverAName() throws Exception {
        String secret = "NOM-DE-DOSSIER-SECRET";
        UUID folder = api.createFolderOk(sales, misc, secret);
        api.renameFolder(sales, folder, secret + "-2").andExpect(status().isOk());
        api.moveFolder(sales, folder, contracts).andExpect(status().isOk());
        api.deleteFolder(sales, folder).andExpect(status().isNoContent());

        var entries = audit.entries(agencyId).stream().filter(e -> e.action().startsWith("FOLDER_")).toList();
        assertThat(entries).extracting(AuditTestData.Row::action)
                .containsExactlyInAnyOrder("FOLDER_CREATED", "FOLDER_RENAMED", "FOLDER_MOVED", "FOLDER_DELETED");
        assertThat(entries).allSatisfy(e -> {
            assertThat(e.entityType()).isEqualTo("FOLDER");
            assertThat(e.entityId()).isEqualTo(folder.toString());
            assertThat(e.actorType()).isEqualTo("AGENCY_USER");
            assertThat(e.details()).doesNotContain(secret);
        });
    }

    // ---- concurrence

    @Test
    void twoSimultaneousCreationsOfTheSameNameLeaveExactlyOne() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<Integer>> results = new java.util.ArrayList<>();
            for (int i = 0; i < 2; i++) {
                results.add(pool.submit(() -> {
                    start.await();
                    return api.createFolder(sales, misc, "Course").andReturn().getResponse().getStatus();
                }));
            }
            start.countDown();
            List<Integer> statuses = List.of(results.get(0).get(60, TimeUnit.SECONDS),
                    results.get(1).get(60, TimeUnit.SECONDS));

            assertThat(statuses).containsExactlyInAnyOrder(201, 409);
        } finally {
            pool.shutdownNow();
        }
    }

    private UUID createSensitive(String name) throws Exception {
        return api.createFolderOk(sales, identity, name);
    }
}
