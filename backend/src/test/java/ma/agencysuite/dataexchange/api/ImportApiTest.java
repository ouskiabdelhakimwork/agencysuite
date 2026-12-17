package ma.agencysuite.dataexchange.api;

import static ma.agencysuite.TestTokens.agency;
import static ma.agencysuite.TestTokens.agencyUser;
import static ma.agencysuite.dataexchange.ImportSamples.utf8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.UUID;
import ma.agencysuite.ResponseEcho;
import ma.agencysuite.dataexchange.ImportSamples;
import ma.agencysuite.files.FakeClamd;
import ma.agencysuite.files.FilesApi;
import ma.agencysuite.files.FilesTest;
import ma.agencysuite.iam.IamTestData;
import ma.agencysuite.iam.domain.UserStatus;
import ma.agencysuite.platform.PlatformTestData;
import ma.agencysuite.shared.tasks.TaskRunnerAccess;
import ma.agencysuite.shared.tenant.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * API des imports (etape 7, lot 7a1) : depot, antivirus, lecture, correspondance proposee, abandon, purge, droits,
 * isolation entre agences, journal et journaux. Meme contexte Spring que les tests de fichiers.
 */
@FilesTest
@ExtendWith(OutputCaptureExtension.class)
class ImportApiTest {

    private static final String IMPORTS = "/api/v1/imports";
    private static final String FILE_NAME = "liste-secrete-clients.csv";
    private static final String CSV = "Raison sociale;E-mail;Téléphone;Colonne libre\n"
            + "Societe Fictive Atlas;contact@example.test;0612345678;x\n"
            + "Client Fictif Deux;deux@example.test;;x\n";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private PlatformTestData data;
    @Autowired
    private IamTestData iam;
    @Autowired
    private TaskRunnerAccess runner;
    @Autowired
    private ma.agencysuite.shared.crypto.EncryptedObjectStore store;
    @Autowired
    private TransactionTemplate transaction;
    @Autowired
    private EntityManager entityManager;

    private final String suffix = PlatformTestData.randomSuffix();
    private UUID agencyA;
    private UUID agencyB;

    @BeforeEach
    void createTwoAgencies() {
        FakeClamd.clean();
        agencyA = data.createAgency("imp-a-" + suffix);
        agencyB = data.createAgency("imp-b-" + suffix);
    }

    @AfterEach
    void cleanUp() {
        data.deleteAgenciesWithSuffix(suffix);
    }

    /** Nom dont l'extension suit le contenu : {@code .xlsx} pour une archive, {@code .csv} sinon. */
    private ResultActions upload(JwtRequestPostProcessor token, byte[] content) throws Exception {
        boolean archive = content.length > 1 && content[0] == 'P' && content[1] == 'K';
        return upload(token, content, archive ? "liste-secrete-clients.xlsx" : FILE_NAME);
    }

    private ResultActions upload(JwtRequestPostProcessor token, byte[] content, String name) throws Exception {
        return mvc.perform(post(IMPORTS).param("entityType", "CUSTOMER").with(token)
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .header("X-File-Name", FilesApi.encodeName(name)).content(content));
    }

    private UUID uploadOk(byte[] content) throws Exception {
        String body = upload(agency(agencyA), content).andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("SCANNING")).andReturn().getResponse().getContentAsString();
        return UUID.fromString(JsonPath.read(body, "$.id"));
    }

    private ResultActions read(JwtRequestPostProcessor token, UUID id) throws Exception {
        return mvc.perform(get(IMPORTS + "/" + id).with(token));
    }

    /** Antivirus puis lecture. */
    private void runTasks() {
        runner.runNow(100);
        runner.runNow(100);
    }

    @SuppressWarnings("unchecked")
    private <T> List<T> sql(String query, UUID id) {
        return TenantContext.callAsPlatform(() -> transaction.execute(s -> (List<T>) entityManager
                .createNativeQuery(query).setParameter("id", id.toString()).getResultList()));
    }

    private List<String> auditActions(UUID importId) {
        return sql("SELECT action FROM audit_log WHERE entity_id = :id ORDER BY occurred_at, id", importId);
    }

    private void makePurgeDue(UUID importId) {
        TenantContext.runAsPlatform(() -> transaction.executeWithoutResult(s -> entityManager
                .createNativeQuery("UPDATE background_task SET run_after = now() - interval '5 seconds' "
                        + "WHERE type = 'IMPORT_PURGE' AND payload ->> 'jobId' = :id")
                .setParameter("id", importId.toString()).executeUpdate()));
    }

    @Test
    void aCsvIsScannedThenReadAndColumnsAreProposed(CapturedOutput output) throws Exception {
        UUID id = uploadOk(utf8(CSV));
        runTasks();

        read(agency(agencyA), id).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("MAPPING"))
                .andExpect(jsonPath("$.format").value("CSV"))
                .andExpect(jsonPath("$.originalName").value(FILE_NAME))
                .andExpect(jsonPath("$.rowsTotal").value(2))
                .andExpect(jsonPath("$.columns[*].field").value(org.hamcrest.Matchers.contains("NAME", "EMAIL",
                        "PHONE", "IGNORE")))
                .andExpect(jsonPath("$.columns[3].samples.length()").value(1));
        assertThat(auditActions(id)).containsExactly("IMPORT_STARTED");
        assertThat(output.getAll()).doesNotContain(FILE_NAME, "Societe Fictive Atlas", "contact@example.test",
                "0612345678");
    }

    @Test
    void anExcelWorkbookIsRead() throws Exception {
        UUID id = uploadOk(ImportSamples.xlsx(List.of(List.of("الاسم", "الهاتف"), List.of("عميل وهمي", "0612345678"))));
        runTasks();

        read(agency(agencyA), id).andExpect(jsonPath("$.status").value("MAPPING"))
                .andExpect(jsonPath("$.columns[0].field").value("NAME"))
                .andExpect(jsonPath("$.columns[1].field").value("PHONE"));
    }

    @Test
    void aRefusedFileCreatesNothingAndEchoesNothing() throws Exception {
        String body = upload(agency(agencyA), ImportSamples.ole2("Workbook"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.type").value("urn:agencysuite:problem:xls-not-supported"))
                .andReturn().getResponse().getContentAsString();
        ResponseEcho.assertNotEchoed(body, "liste-secrete");
        upload(agency(agencyA), new byte[5 * 1024 * 1024 + 1]).andExpect(status().isContentTooLarge());

        mvc.perform(get(IMPORTS).with(agency(agencyA))).andExpect(jsonPath("$.totalElements").value(0));
    }

    @Test
    void theExtensionMustMatchTheContent() throws Exception {
        byte[] workbook = ImportSamples.xlsx(List.of(List.of("Nom"), List.of("Client Fictif")));
        for (Object[] refused : new Object[][] {
                {utf8(CSV), "faux-classeur.xlsx"},
                {utf8(CSV), "liste.txt"},
                {utf8(CSV), "liste"},
                {workbook, "classeur.csv"}}) {
            String body = upload(agency(agencyA), (byte[]) refused[0], (String) refused[1])
                    .andExpect(status().isUnsupportedMediaType())
                    .andExpect(jsonPath("$.type").value("urn:agencysuite:problem:import-extension-mismatch"))
                    .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString(".csv")))
                    .andReturn().getResponse().getContentAsString();
            ResponseEcho.assertNotEchoed(body, "faux-classeur", "Client Fictif");
        }
        mvc.perform(get(IMPORTS).with(agency(agencyA))).andExpect(jsonPath("$.totalElements").value(0));
        upload(agency(agencyA), utf8(CSV), "LISTE.CSV").andExpect(status().isAccepted());
    }

    /** A l'abandon et a la purge, plus rien n'identifie le fichier ; l'historique garde le reste. */
    @Test
    void cancellingAndPurgingEraseTheNameAndTheFingerprint() throws Exception {
        UUID cancelled = uploadOk(utf8(CSV));
        UUID purged = uploadOk(utf8(CSV));
        runTasks();
        read(agency(agencyA), cancelled).andExpect(jsonPath("$.originalName").value(FILE_NAME));

        mvc.perform(delete(IMPORTS + "/" + cancelled).with(agency(agencyA))).andExpect(status().isNoContent());
        makePurgeDue(purged);
        runner.runNow(100);

        for (UUID id : List.of(cancelled, purged)) {
            assertThat(sql("SELECT original_name FROM import_job WHERE id::text = :id", id)).containsOnlyNulls();
            assertThat(sql("SELECT sha256 FROM import_job WHERE id::text = :id", id)).containsOnlyNulls();
            read(agency(agencyA), id).andExpect(jsonPath("$.originalName").doesNotExist())
                    .andExpect(jsonPath("$.entityType").value("CUSTOMER"))
                    .andExpect(jsonPath("$.format").value("CSV"))
                    .andExpect(jsonPath("$.createdAt").isNotEmpty())
                    .andExpect(jsonPath("$.rowsTotal").value(2));
        }
    }

    private boolean fileStored(UUID importId) {
        return TenantContext.callAsAgency(new ma.agencysuite.shared.tenant.AgencyId(agencyA),
                () -> store.exists("agencies/" + agencyA + "/imports/" + importId));
    }

    /** Abandon avant le passage des taches, purge, fichier infecte : l'objet chiffre disparait du stockage. */
    @Test
    void theStoredFileIsErasedAndLaterTasksDoNothing() throws Exception {
        UUID cancelled = uploadOk(utf8(CSV));
        assertThat(fileStored(cancelled)).isTrue();
        mvc.perform(delete(IMPORTS + "/" + cancelled).with(agency(agencyA))).andExpect(status().isNoContent());
        assertThat(fileStored(cancelled)).isFalse();
        runTasks();
        read(agency(agencyA), cancelled).andExpect(jsonPath("$.status").value("CANCELLED"));

        UUID purged = uploadOk(utf8(CSV));
        runTasks();
        assertThat(fileStored(purged)).isTrue();
        makePurgeDue(purged);
        runner.runNow(100);
        assertThat(fileStored(purged)).isFalse();

        FakeClamd.finding("Win.Test.Signature");
        UUID infected = uploadOk(utf8(CSV));
        runTasks();
        assertThat(fileStored(infected)).isFalse();
    }

    @Test
    void anInfectedFileIsRejectedAndErased() throws Exception {
        FakeClamd.finding("Win.Test.Signature");
        UUID id = uploadOk(utf8(CSV));
        runTasks();

        read(agency(agencyA), id).andExpect(jsonPath("$.status").value("REJECTED"))
                .andExpect(jsonPath("$.rejectionCode").value("import-file-infected"))
                .andExpect(jsonPath("$.columns.length()").value(0));
        assertThat(auditActions(id)).containsExactly("IMPORT_STARTED", "IMPORT_REJECTED");
    }

    @Test
    void withoutAntivirusNothingIsRead() throws Exception {
        FakeClamd.down();
        UUID id = uploadOk(utf8(CSV));
        runTasks();

        read(agency(agencyA), id).andExpect(jsonPath("$.status").value("SCANNING"))
                .andExpect(jsonPath("$.columns.length()").value(0));
    }

    @Test
    void aFileOverTheRowLimitIsRejectedByTheReadingTask() throws Exception {
        UUID id = uploadOk(utf8("Nom\n" + "x\n".repeat(10_001)));
        runTasks();

        read(agency(agencyA), id).andExpect(jsonPath("$.status").value("REJECTED"))
                .andExpect(jsonPath("$.rejectionCode").value("import-too-many-rows"))
                .andExpect(jsonPath("$.rejectionMessage").isNotEmpty());
    }

    /** L'analyseur XML cite des fragments du fichier dans ses messages : aucun ne doit atteindre les journaux. */
    @Test
    void aMalformedWorkbookLeavesNoFragmentOfItInTheLogs(CapturedOutput output) throws Exception {
        for (byte[] workbook : new byte[][] {
                ImportSamples.workbook("<row r=\"1\"><Fictif-Feuille></row>", null),
                ImportSamples.workbook("<row r=\"1\"><c r=\"A1\" t=\"s\"><v>0</v></c></row>",
                        "<si><Fictif-Chaine></si>")}) {
            UUID id = uploadOk(workbook);
            runTasks();

            read(agency(agencyA), id).andExpect(jsonPath("$.rejectionCode").value("import-file-unreadable"));
        }
        assertThat(output.getAll()).doesNotContain("Fictif-Feuille", "Fictif-Chaine");
    }

    @Test
    void cancellingErasesTheValuesAtOnce() throws Exception {
        UUID id = uploadOk(utf8(CSV));
        runTasks();

        mvc.perform(delete(IMPORTS + "/" + id).with(agency(agencyA))).andExpect(status().isNoContent());

        read(agency(agencyA), id).andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.columns.length()").value(0));
        assertThat(sql("SELECT samples::text FROM import_job WHERE id::text = :id", id)).containsOnlyNulls();
        mvc.perform(delete(IMPORTS + "/" + id).with(agency(agencyA))).andExpect(status().isConflict())
                .andExpect(jsonPath("$.type").value("urn:agencysuite:problem:import-not-cancellable"));
        assertThat(auditActions(id)).containsExactly("IMPORT_STARTED", "IMPORT_CANCELLED");
    }

    @Test
    void thePurgeIsScheduledAndExpiresAnImportThatWasNotApplied() throws Exception {
        UUID id = uploadOk(utf8(CSV));
        runTasks();
        read(agency(agencyA), id).andExpect(jsonPath("$.status").value("MAPPING"));

        makePurgeDue(id);
        runner.runNow(100);

        read(agency(agencyA), id).andExpect(jsonPath("$.status").value("EXPIRED"))
                .andExpect(jsonPath("$.rowsTotal").value(2))
                .andExpect(jsonPath("$.columns.length()").value(0));
        assertThat(sql("SELECT header::text FROM import_job WHERE id::text = :id", id)).containsOnlyNulls();
        assertThat(auditActions(id)).containsExactly("IMPORT_STARTED", "IMPORT_EXPIRED");
    }

    @Test
    void anotherAgencySeesNothing() throws Exception {
        UUID id = uploadOk(utf8(CSV));
        runTasks();

        read(agency(agencyB), id).andExpect(status().isNotFound());
        mvc.perform(delete(IMPORTS + "/" + id).with(agency(agencyB))).andExpect(status().isNotFound());
        mvc.perform(get(IMPORTS).with(agency(agencyB))).andExpect(jsonPath("$.totalElements").value(0));
        read(agency(agencyA), id).andExpect(jsonPath("$.status").value("MAPPING"));
    }

    @Test
    void withoutDataImportEveryRouteIsForbidden() throws Exception {
        UUID id = uploadOk(utf8(CSV));
        for (String role : new String[] {"SALES", "OPERATIONS", "ACCOUNTANT"}) {
            JwtRequestPostProcessor token = agencyUser(agencyA, iam.createUser(agencyA, UserStatus.ACTIVE, role));
            upload(token, utf8(CSV)).andExpect(status().isForbidden());
            read(token, id).andExpect(status().isForbidden());
            mvc.perform(get(IMPORTS).with(token)).andExpect(status().isForbidden());
            mvc.perform(get(IMPORTS + "/templates/customers").with(token)).andExpect(status().isForbidden());
            mvc.perform(delete(IMPORTS + "/" + id).with(token)).andExpect(status().isForbidden());
        }
    }

    @Test
    void theTemplateComesInTheUsersLanguageWithoutData() throws Exception {
        for (String language : new String[] {"fr", "ar", "en"}) {
            byte[] template = mvc.perform(get(IMPORTS + "/templates/customers").with(agency(agencyA))
                            .header(HttpHeaders.ACCEPT_LANGUAGE, language))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();

            // Relu par l'import : accepte, et aucune ligne de donnees
            UUID id = uploadOk(template);
            runTasks();
            read(agency(agencyA), id).andExpect(jsonPath("$.rejectionCode").value("import-no-data-rows"));
        }
    }
}
