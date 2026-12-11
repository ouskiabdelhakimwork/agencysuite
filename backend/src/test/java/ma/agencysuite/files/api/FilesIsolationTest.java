package ma.agencysuite.files.api;

import static ma.agencysuite.TestTokens.agency;
import static ma.agencysuite.files.FilesApi.expectProblem;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.persistence.EntityManager;
import java.util.UUID;
import java.util.function.Supplier;
import ma.agencysuite.crm.CrmApi;
import ma.agencysuite.files.FakeClamd;
import ma.agencysuite.files.FileSamples;
import ma.agencysuite.files.FilesApi;
import ma.agencysuite.files.FilesTest;
import ma.agencysuite.files.FilesTestData;
import ma.agencysuite.platform.PlatformTestData;
import ma.agencysuite.shared.tasks.TaskRunnerAccess;
import ma.agencysuite.shared.tenant.AgencyId;
import ma.agencysuite.shared.tenant.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Isolation entre agences (etape 6, lot 2a) : l'agence B ne voit, ne telecharge, ne depose, ne relance et ne compte
 * jamais les dossiers, fichiers ni l'espace utilise de l'agence A (404 par l'API ; Row Level Security en SQL direct).
 * Les cles etrangeres composees (V14) interdisent aussi, meme en perimetre plateforme, qu'une fiche pointe vers un
 * dossier d'une autre agence.
 */
@FilesTest
class FilesIsolationTest {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private PlatformTestData data;
    @Autowired
    private FilesTestData filesData;
    @Autowired
    private TaskRunnerAccess runner;
    @Autowired
    private TransactionTemplate transaction;
    @Autowired
    private EntityManager entityManager;

    private final String suffix = PlatformTestData.randomSuffix();
    private FilesApi api;
    private UUID agencyA;
    private UUID agencyB;
    private UUID customerOfA;
    private UUID folderOfA;
    private UUID fileOfA;

    @BeforeEach
    void createTwoAgenciesAndAFileInA() throws Exception {
        FakeClamd.clean();
        api = new FilesApi(mvc);
        agencyA = data.createAgency("fiso-a-" + suffix);
        agencyB = data.createAgency("fiso-b-" + suffix);
        data.subscribe(agencyA, "STARTER");
        data.subscribe(agencyB, "STARTER");
        customerOfA = new CrmApi(mvc).createOk(agency(agencyA), CrmApi.individual("Client A " + suffix));
        folderOfA = api.folderId(agency(agencyA), "customer", customerOfA, "MISC");
        fileOfA = api.uploadOk(agency(agencyA), folderOfA, "secret-de-a.pdf", FileSamples.pdf(2000));
        runner.runNow(100);
    }

    @AfterEach
    void cleanUp() {
        data.deleteAgenciesWithSuffix(suffix);
    }

    // ---- API

    @Test
    void anotherAgencyCannotReadOrDownloadOrRescanAFile() throws Exception {
        expectProblem(api.get(agency(agencyB), fileOfA), 404, "not-found");
        expectProblem(api.content(agency(agencyB), fileOfA), 404, "not-found");
        expectProblem(api.rescan(agency(agencyB), fileOfA), 404, "not-found");
        api.get(agency(agencyA), fileOfA).andExpect(status().isOk());
    }

    @Test
    void anotherAgencyCannotListOrUploadIntoAFolder() throws Exception {
        expectProblem(api.list(agency(agencyB), folderOfA), 404, "not-found");
        expectProblem(api.upload(agency(agencyB), folderOfA, "intrus.pdf", FileSamples.pdf()), 404, "not-found");
        assertThat(filesData.countFiles(agencyA)).isEqualTo(1);
        assertThat(filesData.countFiles(agencyB)).isZero();
        assertThat(filesData.usedBytes(agencyB)).isZero();
    }

    @Test
    void anotherAgencyCannotOpenTheSpaceOfACustomer() throws Exception {
        expectProblem(api.workspace(agency(agencyB), "customer", customerOfA), 404, "not-found");
        assertThat(filesData.countFolders(agencyB)).isZero();
    }

    @Test
    void theInternalSpacesAreSeparate() throws Exception {
        api.internalFolders(agency(agencyA)).andExpect(status().isOk());
        UUID internalOfA = api.internalFolderId(agency(agencyA), "AGENCY");

        expectProblem(api.list(agency(agencyB), internalOfA), 404, "not-found");
    }

    // ---- lot 2b : gestion, corbeille, dossiers, usage

    @Test
    void anotherAgencyCannotRenameMoveDeleteOrRestoreAFile() throws Exception {
        UUID trashedOfA = api.uploadOk(agency(agencyA), folderOfA, "corbeille-de-a.pdf", FileSamples.pdf());
        api.deleteFile(agency(agencyA), trashedOfA).andExpect(status().isNoContent());

        expectProblem(api.renameFile(agency(agencyB), fileOfA, "pirate.pdf"), 404, "not-found");
        expectProblem(api.moveFile(agency(agencyB), fileOfA, folderOfA), 404, "not-found");
        expectProblem(api.deleteFile(agency(agencyB), fileOfA), 404, "not-found");
        expectProblem(api.restoreFile(agency(agencyB), trashedOfA), 404, "not-found");

        assertThat(filesData.nameOf(fileOfA)).isEqualTo("secret-de-a.pdf");
        assertThat(filesData.statusOf(trashedOfA)).isNotNull();
        api.get(agency(agencyA), fileOfA).andExpect(status().isOk());
        api.restoreFile(agency(agencyA), trashedOfA).andExpect(status().isOk());
    }

    @Test
    void anotherAgencyCannotMoveItsOwnFileIntoAFolderOfA() throws Exception {
        UUID customerOfB = new CrmApi(mvc).createOk(agency(agencyB), CrmApi.individual("Client B " + suffix));
        UUID folderOfB = api.folderId(agency(agencyB), "customer", customerOfB, "MISC");
        UUID fileOfB = api.uploadOk(agency(agencyB), folderOfB, "de-b.pdf", FileSamples.pdf());

        expectProblem(api.moveFile(agency(agencyB), fileOfB, folderOfA), 404, "not-found");
        assertThat(filesData.folderOf(fileOfB)).isEqualTo(folderOfB);
        assertThat(filesData.countFiles(agencyA)).isEqualTo(1);
    }

    @Test
    void anotherAgencyCannotCreateRenameMoveOrDeleteAFolder() throws Exception {
        UUID userFolderOfA = api.createFolderOk(agency(agencyA), folderOfA, "Dossier de A");
        UUID customerOfB = new CrmApi(mvc).createOk(agency(agencyB), CrmApi.individual("Client B " + suffix));
        UUID folderOfB = api.folderId(agency(agencyB), "customer", customerOfB, "MISC");
        UUID userFolderOfB = api.createFolderOk(agency(agencyB), folderOfB, "Dossier de B");

        expectProblem(api.createFolder(agency(agencyB), folderOfA, "intrus"), 404, "not-found");
        expectProblem(api.createRootFolder(agency(agencyB), "customer", customerOfA, "intrus"), 404, "not-found");
        expectProblem(api.renameFolder(agency(agencyB), userFolderOfA, "pirate"), 404, "not-found");
        expectProblem(api.moveFolder(agency(agencyB), userFolderOfA, folderOfB), 404, "not-found");
        expectProblem(api.moveFolder(agency(agencyB), userFolderOfB, userFolderOfA), 404, "not-found");
        expectProblem(api.deleteFolder(agency(agencyB), userFolderOfA), 404, "not-found");

        api.workspace(agency(agencyA), "customer", customerOfA)
                .andExpect(jsonPath("$[?(@.id=='" + userFolderOfA + "')].name").value("Dossier de A"));
        assertThat(filesData.countFolders(agencyA)).isEqualTo(5);
    }

    @Test
    void anotherAgencyCannotListTheTrashOfASpaceOfA() throws Exception {
        api.deleteFile(agency(agencyA), fileOfA).andExpect(status().isNoContent());

        expectProblem(api.trash(agency(agencyB), "customer", customerOfA), 404, "not-found");
        api.internalTrash(agency(agencyB)).andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(0));
        api.trash(agency(agencyA), "customer", customerOfA).andExpect(jsonPath("$.totalElements").value(1));
    }

    @Test
    void theUsageOfOneAgencyNeverCountsTheFilesOfAnother() throws Exception {
        api.usage(agency(agencyA)).andExpect(jsonPath("$.usedBytes").value(2000));
        api.usage(agency(agencyB)).andExpect(jsonPath("$.usedBytes").value(0));
    }

    // ---- Row Level Security, en SQL direct (le filtre Hibernate ne s'applique pas)

    @Test
    void rowLevelSecurityHidesTheRowsOfAnotherAgencyInSql() {
        for (String table : new String[] {"folder", "stored_file", "file_storage_usage"}) {
            Number seenByA = asAgency(agencyA, () -> count(table));
            Number seenByB = asAgency(agencyB, () -> count(table));

            assertThat(seenByA.longValue()).as("lignes de " + table + " vues par A").isGreaterThan(0);
            assertThat(seenByB.longValue()).as("lignes de " + table + " vues par B").isZero();
        }
    }

    @Test
    void anotherAgencyCannotUpdateOrDeleteRowsInSql() {
        int updatedFiles = asAgency(agencyB, () -> entityManager
                .createNativeQuery("UPDATE stored_file SET name = 'pirate.pdf' WHERE id = :id")
                .setParameter("id", fileOfA).executeUpdate());
        int deletedFiles = asAgency(agencyB, () -> entityManager
                .createNativeQuery("DELETE FROM stored_file WHERE id = :id")
                .setParameter("id", fileOfA).executeUpdate());
        int updatedFolders = asAgency(agencyB, () -> entityManager
                .createNativeQuery("UPDATE folder SET name = 'pirate' WHERE id = :id")
                .setParameter("id", folderOfA).executeUpdate());
        int updatedUsage = asAgency(agencyB, () -> entityManager
                .createNativeQuery("UPDATE file_storage_usage SET used_bytes = 0").executeUpdate());

        assertThat(updatedFiles).isZero();
        assertThat(deletedFiles).isZero();
        assertThat(updatedFolders).isZero();
        assertThat(updatedUsage).isZero();
        assertThat(filesData.usedBytes(agencyA)).isEqualTo(2000);
        assertThat(filesData.countFiles(agencyA)).isEqualTo(1);
    }

    @Test
    void anotherAgencyCannotInsertRowsForAnAgencyItDoesNotBelongTo() {
        assertThatThrownBy(() -> asAgency(agencyB, () -> entityManager.createNativeQuery("""
                INSERT INTO file_storage_usage (id, agency_id, used_bytes, created_at, updated_at, version)
                VALUES (:id, :a, 0, now(), now(), 0)
                """).setParameter("id", UUID.randomUUID()).setParameter("a", agencyA).executeUpdate()))
                .rootCause()
                .hasMessageContaining("row-level security");
        assertThatThrownBy(() -> asAgency(agencyB, () -> entityManager.createNativeQuery("""
                INSERT INTO folder (id, agency_id, workspace_type, name, created_at, updated_at, version)
                VALUES (:id, :a, 'INTERNAL', 'intrus', now(), now(), 0)
                """).setParameter("id", UUID.randomUUID()).setParameter("a", agencyA).executeUpdate()))
                .rootCause()
                .hasMessageContaining("row-level security");
    }

    // ---- cles etrangeres composees (meme en perimetre plateforme, ou la RLS laisse tout passer)

    @Test
    void aFileCannotPointToAFolderOfAnotherAgency() {
        assertThatThrownBy(() -> asPlatform(() -> entityManager.createNativeQuery("""
                INSERT INTO stored_file (id, agency_id, folder_id, name, content_type, size, storage_key, status,
                    sensitive, created_at, updated_at, version)
                VALUES (:id, :b, :folder, 'a.pdf', 'application/pdf', 10, :key, 'UPLOADING', false, now(), now(), 0)
                """).setParameter("id", UUID.randomUUID()).setParameter("b", agencyB)
                .setParameter("folder", folderOfA).setParameter("key", "agencies/" + agencyB + "/files/x")
                .executeUpdate()))
                .rootCause()
                .hasMessageContaining("fk_stored_file_folder_same_agency");
    }

    @Test
    void aFolderCannotHaveAParentInAnotherAgency() {
        assertThatThrownBy(() -> asPlatform(() -> entityManager.createNativeQuery("""
                INSERT INTO folder (id, agency_id, workspace_type, parent_id, name, created_at, updated_at, version)
                VALUES (:id, :b, 'INTERNAL', :parent, 'sous-dossier', now(), now(), 0)
                """).setParameter("id", UUID.randomUUID()).setParameter("b", agencyB)
                .setParameter("parent", folderOfA).executeUpdate()))
                .rootCause()
                .hasMessageContaining("fk_folder_parent_same_agency");
    }

    // ---- contraintes de la migration

    /**
     * Un dossier type est a la racine et porte sa cle pour nom : un doublon viole donc a la fois l'unicite du nom parmi
     * les freres et celle de la cle ; PostgreSQL signale la premiere verifiee. Les deux sont reconnues par leur nom.
     */
    @Test
    void theDatabaseRefusesASecondStandardFolderOfTheSameKeyInASpace() {
        assertThatThrownBy(() -> asPlatform(() -> entityManager.createNativeQuery("""
                INSERT INTO folder (id, agency_id, workspace_type, workspace_id, name, system_key, created_at,
                    updated_at, version)
                VALUES (:id, :a, 'CUSTOMER', :customer, 'MISC', 'MISC', now(), now(), 0)
                """).setParameter("id", UUID.randomUUID()).setParameter("a", agencyA)
                .setParameter("customer", customerOfA).executeUpdate()))
                .rootCause()
                .hasMessageMatching("(?s).*(uk_folder_system_key|uk_folder_sibling_name).*");
    }

    @Test
    void aStandardFolderMustBeAtTheRootAndNamedAfterItsKey() {
        assertThatThrownBy(() -> asPlatform(() -> entityManager.createNativeQuery("""
                INSERT INTO folder (id, agency_id, workspace_type, workspace_id, name, system_key, created_at,
                    updated_at, version)
                VALUES (:id, :a, 'CUSTOMER', :customer, 'Autre nom', 'AUTRE', now(), now(), 0)
                """).setParameter("id", UUID.randomUUID()).setParameter("a", agencyA)
                .setParameter("customer", customerOfA).executeUpdate()))
                .rootCause()
                .hasMessageContaining("ck_folder_system_root");
    }

    @Test
    void anInternalFolderHasNoWorkspaceIdAndTheOthersDo() {
        assertThatThrownBy(() -> asPlatform(() -> entityManager.createNativeQuery("""
                INSERT INTO folder (id, agency_id, workspace_type, workspace_id, name, created_at, updated_at, version)
                VALUES (:id, :a, 'INTERNAL', :customer, 'x', now(), now(), 0)
                """).setParameter("id", UUID.randomUUID()).setParameter("a", agencyA)
                .setParameter("customer", customerOfA).executeUpdate()))
                .rootCause()
                .hasMessageContaining("ck_folder_workspace_id");
        assertThatThrownBy(() -> asPlatform(() -> entityManager.createNativeQuery("""
                INSERT INTO folder (id, agency_id, workspace_type, name, created_at, updated_at, version)
                VALUES (:id, :a, 'CUSTOMER', 'x', now(), now(), 0)
                """).setParameter("id", UUID.randomUUID()).setParameter("a", agencyA).executeUpdate()))
                .rootCause()
                .hasMessageContaining("ck_folder_workspace_id");
    }

    @Test
    void theDatabaseRefusesASecondFolderOfTheSameNameAmongSiblingsAtTheRootOfTheInternalSpace() {
        asPlatform(() -> entityManager.createNativeQuery("""
                INSERT INTO folder (id, agency_id, workspace_type, name, created_at, updated_at, version)
                VALUES (:id, :a, 'INTERNAL', 'Doublon', now(), now(), 0)
                """).setParameter("id", UUID.randomUUID()).setParameter("a", agencyA).executeUpdate());

        assertThatThrownBy(() -> asPlatform(() -> entityManager.createNativeQuery("""
                INSERT INTO folder (id, agency_id, workspace_type, name, created_at, updated_at, version)
                VALUES (:id, :a, 'INTERNAL', 'Doublon', now(), now(), 0)
                """).setParameter("id", UUID.randomUUID()).setParameter("a", agencyA).executeUpdate()))
                .rootCause()
                .hasMessageContaining("uk_folder_sibling_name");
    }

    /** Une ligne de {@code stored_file} qui viole une contrainte : valeurs SQL litterales, contrainte attendue. */
    private record BadFile(String label, String status, String signature, String scannedAt, String sha256, long size,
            String constraint) {
    }

    private static final String SHA = "'abababababababababababababababababababababababababababababababab'";

    @Test
    void theDatabaseRefusesFileRowsThatContradictTheirStatus() {
        BadFile[] cases = {
            new BadFile("infecte sans motif", "'INFECTED'", "NULL", "now()", SHA, 10, "ck_stored_file_signature"),
            new BadFile("sain avec motif", "'CLEAN'", "'x'", "now()", SHA, 10, "ck_stored_file_signature"),
            new BadFile("sain sans date d'analyse", "'CLEAN'", "NULL", "NULL", SHA, 10, "ck_stored_file_scanned"),
            new BadFile("en attente avec date d'analyse", "'PENDING'", "NULL", "now()", SHA, 10,
                    "ck_stored_file_scanned"),
            new BadFile("SHA-256 mal forme", "'PENDING'", "NULL", "NULL", "'PAS-UN-SHA'", 10, "ck_stored_file_sha256"),
            new BadFile("envoi en cours avec SHA-256", "'UPLOADING'", "NULL", "NULL", SHA, 10,
                    "ck_stored_file_sha256_when_stored"),
            new BadFile("en attente sans SHA-256", "'PENDING'", "NULL", "NULL", "NULL", 10,
                    "ck_stored_file_sha256_when_stored"),
            new BadFile("statut inconnu", "'MYSTERE'", "NULL", "NULL", SHA, 10, "ck_stored_file_status"),
            new BadFile("taille nulle", "'PENDING'", "NULL", "NULL", SHA, 0, "ck_stored_file_size")};
        for (BadFile bad : cases) {
            String sql = "INSERT INTO stored_file (id, agency_id, folder_id, name, content_type, size, storage_key, "
                    + "status, scan_signature, scanned_at, sha256, sensitive, created_at, updated_at, version) "
                    + "VALUES (:id, :a, :folder, 'a.pdf', 'application/pdf', " + bad.size() + ", :key, " + bad.status()
                    + ", " + bad.signature() + ", " + bad.scannedAt() + ", " + bad.sha256()
                    + ", false, now(), now(), 0)";
            assertThatThrownBy(() -> asPlatform(() -> entityManager.createNativeQuery(sql)
                    .setParameter("id", UUID.randomUUID()).setParameter("a", agencyA).setParameter("folder", folderOfA)
                    .setParameter("key", "agencies/" + agencyA + "/files/" + UUID.randomUUID()).executeUpdate()))
                    .as(bad.label()).rootCause().hasMessageContaining(bad.constraint());
        }
    }

    @Test
    void theDatabaseRefusesTwoFilesWithTheSameStorageKey() {
        String key = "agencies/" + agencyA + "/files/" + fileOfA;

        assertThatThrownBy(() -> asPlatform(() -> entityManager.createNativeQuery("""
                INSERT INTO stored_file (id, agency_id, folder_id, name, content_type, size, storage_key, status,
                    sha256, sensitive, created_at, updated_at, version)
                VALUES (:id, :a, :folder, 'b.pdf', 'application/pdf', 10, :key, 'PENDING',
                    'abababababababababababababababababababababababababababababababab', false, now(), now(), 0)
                """).setParameter("id", UUID.randomUUID()).setParameter("a", agencyA).setParameter("folder", folderOfA)
                .setParameter("key", key).executeUpdate()))
                .rootCause()
                .hasMessageContaining("uk_stored_file_storage_key");
    }

    private Number count(String table) {
        return (Number) entityManager.createNativeQuery("SELECT count(*) FROM " + table).getSingleResult();
    }

    private <T> T asAgency(UUID agency, Supplier<T> work) {
        return TenantContext.callAsAgency(new AgencyId(agency), () -> transaction.execute(status -> work.get()));
    }

    private <T> T asPlatform(Supplier<T> work) {
        return TenantContext.callAsPlatform(() -> transaction.execute(status -> work.get()));
    }
}
