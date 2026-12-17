package ma.agencysuite.dataexchange.api;

import static ma.agencysuite.TestTokens.agency;
import static ma.agencysuite.TestTokens.agencyUser;
import static ma.agencysuite.dataexchange.ImportSamples.utf8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import ma.agencysuite.ResponseEcho;
import ma.agencysuite.TestTokens;
import ma.agencysuite.files.FakeClamd;
import ma.agencysuite.files.FilesApi;
import ma.agencysuite.files.FilesTest;
import ma.agencysuite.iam.IamTestData;
import ma.agencysuite.iam.domain.UserStatus;
import ma.agencysuite.platform.PlatformTestData;
import ma.agencysuite.shared.antivirus.FakeClamdServer.Behavior;
import ma.agencysuite.shared.crypto.EncryptedObjectStore;
import ma.agencysuite.shared.tasks.TaskRunnerAccess;
import ma.agencysuite.shared.tenant.AgencyId;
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
 * Validation, doublons et application d'un import de clients (etape 7, lot 7a2) : parcours par l'API, taches executees
 * a la main. Valeurs fictives uniquement.
 */
@FilesTest
@ExtendWith(OutputCaptureExtension.class)
class ImportApplyApiTest {

    private static final String IMPORTS = "/api/v1/imports";
    private static final String HEADER = "Type;Nom;E-mail;Téléphone;ICE;Responsable;Pays;Source;Notes\n";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private PlatformTestData data;
    @Autowired
    private IamTestData iam;
    @Autowired
    private TaskRunnerAccess runner;
    @Autowired
    private EncryptedObjectStore store;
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
        agencyA = data.createAgency("imv-a-" + suffix);
        agencyB = data.createAgency("imv-b-" + suffix);
    }

    @AfterEach
    void cleanUp() {
        FakeClamd.clean();
        data.deleteAgenciesWithSuffix(suffix);
    }

    // ---- aides

    private UUID upload(UUID agencyId, String csv) throws Exception {
        String body = mvc.perform(post(IMPORTS).param("entityType", "CUSTOMER").with(agency(agencyId))
                        .contentType(MediaType.APPLICATION_OCTET_STREAM)
                        .header("X-File-Name", FilesApi.encodeName("clients-fictifs.csv")).content(utf8(csv)))
                .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
        return UUID.fromString(JsonPath.read(body, "$.id"));
    }

    /** Depot, antivirus, lecture. */
    private UUID analyzed(UUID agencyId, String csv) throws Exception {
        UUID id = upload(agencyId, csv);
        runner.runNow(100);
        runner.runNow(100);
        return id;
    }

    private List<String> proposed(UUID agencyId, UUID id) throws Exception {
        String body = read(agency(agencyId), id).andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.columns[*].field");
    }

    private ResultActions chooseMapping(JwtRequestPostProcessor token, UUID id, List<String> mapping) throws Exception {
        String json = mapping.stream().map(field -> "\"" + field + "\"").collect(Collectors.joining(",", "[", "]"));
        return mvc.perform(put(IMPORTS + "/" + id + "/mapping").with(token).contentType(MediaType.APPLICATION_JSON)
                .content("{\"version\":" + version(id) + ",\"mapping\":" + json + "}"));
    }

    /** Version courante, lue avec le gerant de l'agence A (celle des imports de ces aides). */
    private long version(UUID id) {
        return this.<Number>sql("SELECT version FROM import_job WHERE id::text = :id", id).getFirst().longValue();
    }

    /** Apercu pret avec la correspondance proposee. */
    private UUID ready(String csv) throws Exception {
        UUID id = analyzed(agencyA, csv);
        chooseMapping(agency(agencyA), id, proposed(agencyA, id)).andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("VALIDATING"));
        runner.runNow(100);
        read(agency(agencyA), id).andExpect(jsonPath("$.status").value("READY"));
        return id;
    }

    private ResultActions confirm(JwtRequestPostProcessor token, UUID id, String forceRows) throws Exception {
        return mvc.perform(post(IMPORTS + "/" + id + "/confirm").with(token).contentType(MediaType.APPLICATION_JSON)
                .content("{\"version\":" + version(id) + ",\"forceRows\":" + forceRows + "}"));
    }

    private void apply(UUID id, String forceRows) throws Exception {
        confirm(agency(agencyA), id, forceRows).andExpect(status().isAccepted());
        runner.runNow(100);
    }

    private ResultActions read(JwtRequestPostProcessor token, UUID id) throws Exception {
        return mvc.perform(get(IMPORTS + "/" + id).with(token));
    }

    private ResultActions rows(UUID id, String query) throws Exception {
        return mvc.perform(get(IMPORTS + "/" + id + "/rows" + query).with(agency(agencyA)));
    }

    private void createCustomer(UUID agencyId, String name, String email) throws Exception {
        mvc.perform(post("/api/v1/customers").with(agency(agencyId)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"type\":\"COMPANY\",\"name\":\"" + name + "\",\"email\":\"" + email + "\"}"))
                .andExpect(status().isCreated());
    }

    @SuppressWarnings("unchecked")
    private <T> List<T> sql(String query, UUID id) {
        return TenantContext.callAsPlatform(() -> transaction.execute(s -> (List<T>) entityManager
                .createNativeQuery(query).setParameter("id", id.toString()).getResultList()));
    }

    private void update(String query, UUID id) {
        TenantContext.runAsPlatform(() -> transaction.executeWithoutResult(s -> entityManager
                .createNativeQuery(query).setParameter("id", id.toString()).executeUpdate()));
    }

    private long customers(UUID agencyId) {
        return this.<Number>sql("SELECT count(*) FROM customer WHERE agency_id::text = :id", agencyId).getFirst()
                .longValue();
    }

    private List<String> auditActions(UUID importId) {
        return sql("SELECT action FROM audit_log WHERE entity_id = :id ORDER BY occurred_at, id", importId);
    }

    private boolean fileStored(UUID importId) {
        return TenantContext.callAsAgency(new AgencyId(agencyA),
                () -> store.exists("agencies/" + agencyA + "/imports/" + importId));
    }

    private static String companies(int count) {
        return HEADER + IntStream.rangeClosed(1, count)
                .mapToObj(i -> "Entreprise;Societe Fictive " + i + ";fictif" + i + "@example.test;;;;;;\n")
                .collect(Collectors.joining());
    }

    // ---- validation

    @Test
    void eachRowFollowsTheRulesOfTheApiAndNamesTheFieldsInError(CapturedOutput output) throws Exception {
        UUID id = ready(HEADER
                + "Entreprise;Societe Fictive Atlas;atlas@example.test;612345678;;;Maroc;Site web;\"ligne 1\nligne 2\"\n"
                + "شركة;عميل وهمي;;;;;إسبانيا;WHATSAPP;\n"
                + "Particulier;Client Fictif;pas-un-email;12;001234567890123;absent@example.test;Nullepart;Pigeon;\n"
                + "Martien;;;;;;;;\n"
                + "COMPANY;Nom‮Fictif;;;;;FR;;\n");

        read(agency(agencyA), id).andExpect(jsonPath("$.rowsValid").value(2))
                .andExpect(jsonPath("$.rowsError").value(3));
        rows(id, "?status=WARNING").andExpect(jsonPath("$.content[0].rowNumber").value(2))
                .andExpect(jsonPath("$.content[0].warnings[0].code").value("phone-leading-zero-restored"))
                .andExpect(jsonPath("$.content[0].values.PHONE").value("612345678"));
        String body = rows(id, "?status=ERROR").andReturn().getResponse().getContentAsString();
        List<Map<String, String>> first = JsonPath.read(body, "$.content[0].errors");
        assertThat(first).extracting(error -> error.get("field") + ":" + error.get("code")).containsExactlyInAnyOrder(
                "COUNTRY:INVALID_COUNTRY", "SOURCE:unknown-value", "OWNER_EMAIL:unknown-owner", "EMAIL:INVALID_EMAIL",
                "PHONE:INVALID_PHONE", "ICE:INVALID");
        List<Map<String, String>> second = JsonPath.read(body, "$.content[1].errors");
        assertThat(second).extracting(error -> error.get("field") + ":" + error.get("code"))
                .containsExactlyInAnyOrder("TYPE:unknown-value", "NAME:REQUIRED");
        List<Map<String, String>> third = JsonPath.read(body, "$.content[2].errors");
        assertThat(third).extracting(error -> error.get("field") + ":" + error.get("code"))
                .containsExactly("NAME:invalid-characters");
        assertThat(output.getAll()).doesNotContain("Societe Fictive Atlas", "atlas@example.test", "612345678",
                "absent@example.test", "clients-fictifs");
    }

    @Test
    void duplicatesAreFoundInTheAgencyAndInTheFileOnly() throws Exception {
        createCustomer(agencyA, "Deja Connu", "connu@example.test");
        createCustomer(agencyB, "Autre Agence", "ailleurs@example.test");
        UUID id = ready(HEADER
                + "Entreprise;Nouveau Un;CONNU@example.test;;;;;;\n"
                + "Entreprise;Nouveau Deux;ailleurs@example.test;0612345678;;;;;\n"
                + "Entreprise;Nouveau Trois;;+212612345678;;;;;\n"
                + "Entreprise;Nouveau Quatre;connu@example.test;;;;;;\n");

        read(agency(agencyA), id).andExpect(jsonPath("$.rowsValid").value(1))
                .andExpect(jsonPath("$.rowsDuplicate").value(3));
        rows(id, "?status=DUPLICATE")
                .andExpect(jsonPath("$.content[0].duplicate.customers[0].name").value("Deja Connu"))
                .andExpect(jsonPath("$.content[1].duplicate.rows[0]").value(3))
                .andExpect(jsonPath("$.content[1].duplicate.customers.length()").value(0))
                .andExpect(jsonPath("$.content[2].duplicate.rows[0]").value(2));

        confirm(agency(agencyA), id, "[3]").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("urn:agencysuite:problem:import-invalid-force-rows"));
        apply(id, "[4]");

        read(agency(agencyA), id).andExpect(jsonPath("$.status").value("DONE"))
                .andExpect(jsonPath("$.rowsImported").value(2));
        assertThat(customers(agencyA)).isEqualTo(3);
        rows(id, "?status=SKIPPED").andExpect(jsonPath("$.totalElements").value(2));
    }

    // ---- application

    @Test
    void theImportIsAppliedInPacketsInTheNameOfItsAuthorAndAReplayCreatesNothing() throws Exception {
        UUID id = ready(companies(150));
        apply(id, "[]");
        read(agency(agencyA), id).andExpect(jsonPath("$.status").value("APPLYING"));
        assertThat(customers(agencyA)).isEqualTo(100);
        // Le premier paquet est rejoue en meme temps que le second : reprise d'un import partiellement applique
        update("UPDATE background_task SET status = 'PENDING', finished_at = NULL, "
                + "run_after = now() - interval '5 seconds' "
                + "WHERE type = 'IMPORT_APPLY' AND status = 'DONE' AND payload ->> 'jobId' = :id", id);
        runner.runNow(100);

        read(agency(agencyA), id).andExpect(jsonPath("$.status").value("DONE"))
                .andExpect(jsonPath("$.rowsImported").value(150));
        UUID author = iam.userId(agencyA, TestTokens.managerSub(agencyA));
        assertThat(sql("SELECT DISTINCT created_by FROM customer WHERE agency_id::text = :id", agencyA))
                .containsExactly(author);
        assertThat(sql("SELECT DISTINCT owner_user_id FROM customer WHERE agency_id::text = :id", agencyA))
                .containsExactly(author);
        assertThat(auditActions(id)).containsExactly("IMPORT_STARTED", "IMPORT_APPLIED");
        assertThat(sql("SELECT actor_id FROM audit_log WHERE entity_id = :id AND action = 'IMPORT_APPLIED'", id))
                .containsExactly(author);

        // Rejeu d'un paquet : les lignes ont deja leur fiche
        update("UPDATE import_job SET status = 'APPLYING' WHERE id::text = :id", id);
        update("UPDATE background_task SET status = 'PENDING', finished_at = NULL, "
                + "run_after = now() - interval '5 seconds' "
                + "WHERE type = 'IMPORT_APPLY' AND payload ->> 'jobId' = :id", id);
        runner.runNow(100);
        assertThat(customers(agencyA)).isEqualTo(150);
    }

    @Test
    void aRightRemovedBetweenTwoPacketsStopsTheImport() throws Exception {
        String sub = TestTokens.managerSub(agencyA);
        UUID id = ready(companies(150));
        apply(id, "[]");
        assertThat(customers(agencyA)).isEqualTo(100);

        iam.disableUser(agencyA, sub);
        runner.runNow(100);

        assertThat(customers(agencyA)).isEqualTo(100);
        assertThat(sql("SELECT status || ':' || rejection_code || ':' || rows_imported FROM import_job "
                + "WHERE id::text = :id", id)).containsExactly("FAILED:importer-not-allowed:100");
        assertThat(auditActions(id)).containsExactly("IMPORT_STARTED", "IMPORT_FAILED");
        assertThat(sql("SELECT row_values::text FROM import_row WHERE job_id::text = :id", id)).containsOnlyNulls();
        assertThat(fileStored(id)).isFalse();
    }

    @Test
    void aRowThatFailsWhileApplyingDoesNotStopTheOthers() throws Exception {
        UUID id = ready(HEADER
                + "Entreprise;Premier Fictif;premier@example.test;;;;;;\n"
                + "Entreprise;Second Fictif;second@example.test;;;;;;\n");
        // Doublon apparu entre l'apercu et la confirmation
        createCustomer(agencyA, "Arrive Entre Temps", "premier@example.test");
        apply(id, "[]");

        read(agency(agencyA), id).andExpect(jsonPath("$.status").value("DONE"))
                .andExpect(jsonPath("$.rowsImported").value(1))
                .andExpect(jsonPath("$.rowsError").value(1));
        rows(id, "?status=ERROR").andExpect(jsonPath("$.content[0].errors[0].code").value("possible-duplicate"));
        assertThat(customers(agencyA)).isEqualTo(2);
    }

    // ---- correspondance memorisee, etats, isolation, droits

    @Test
    void theMappingIsRememberedForThisAgencyOnly() throws Exception {
        String csv = "Colonne Alpha;Colonne Beta\nEntreprise;Societe Fictive\n";
        UUID id = analyzed(agencyA, csv);
        assertThat(proposed(agencyA, id)).containsExactly("IGNORE", "IGNORE");
        chooseMapping(agency(agencyA), id, List.of("TYPE", "NAME")).andExpect(status().isAccepted());
        runner.runNow(100);
        apply(id, "[]");

        assertThat(proposed(agencyA, analyzed(agencyA, csv))).containsExactly("TYPE", "NAME");
        assertThat(proposed(agencyB, analyzed(agencyB, csv))).containsExactly("IGNORE", "IGNORE");
    }

    @Test
    void transitionsAndMappingsAreChecked() throws Exception {
        UUID id = analyzed(agencyA, HEADER + "Entreprise;Societe Fictive;;;;;;;\n");
        confirm(agency(agencyA), id, "[]").andExpect(status().isConflict())
                .andExpect(jsonPath("$.type").value("urn:agencysuite:problem:import-invalid-state"));
        List<String> twice = List.of("NAME", "NAME", "IGNORE", "IGNORE", "IGNORE", "IGNORE", "IGNORE", "IGNORE",
                "IGNORE");
        for (List<String> refused : List.of(twice, List.of("NAME"))) {
            chooseMapping(agency(agencyA), id, refused).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.type").value("urn:agencysuite:problem:import-invalid-mapping"));
        }
    }

    @Test
    void onlyTheUploaderChoosesTheColumnsAndConfirms() throws Exception {
        UUID id = ready(companies(1));
        JwtRequestPostProcessor other = agencyUser(agencyA, iam.createUser(agencyA, UserStatus.ACTIVE, "MANAGER"));

        for (ResultActions refused : List.of(chooseMapping(other, id, proposed(agencyA, id)),
                confirm(other, id, "[]"))) {
            refused.andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.type").value("urn:agencysuite:problem:import-not-owner"));
        }
        read(other, id).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("READY"));
        mvc.perform(get(IMPORTS + "/" + id + "/rows").with(other)).andExpect(status().isOk());
        mvc.perform(delete(IMPORTS + "/" + id).with(other)).andExpect(status().isNoContent());
        assertThat(customers(agencyA)).isZero();
    }

    @Test
    void aMappingWithoutTheRequiredFieldsIsRefused() throws Exception {
        UUID id = analyzed(agencyA, "Colonne Alpha;Colonne Beta\nx;y\n");

        chooseMapping(agency(agencyA), id, List.of("EMAIL", "IGNORE")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("urn:agencysuite:problem:import-mapping-missing-required"))
                .andExpect(jsonPath("$.missingFields").value(org.hamcrest.Matchers.contains("TYPE", "NAME")));
        chooseMapping(agency(agencyA), id, List.of("IGNORE", "NAME")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.missingFields").value(org.hamcrest.Matchers.contains("TYPE")));
        read(agency(agencyA), id).andExpect(jsonPath("$.status").value("MAPPING"));
    }

    /** Comme dans la liste proposee a la saisie : un membre invite peut etre responsable, un membre desactive non. */
    @Test
    void anInvitedMemberCanOwnAnImportedCustomerButNotADisabledOne() throws Exception {
        String invited = iam.createUser(agencyA, UserStatus.INVITED, "SALES");
        String disabled = iam.createUser(agencyA, UserStatus.DISABLED, "SALES");
        UUID id = ready(HEADER
                + "Entreprise;Societe Fictive;;;;user-" + invited.substring(0, 8) + "@example.test;;;\n"
                + "Entreprise;Autre Fictive;;;;user-" + disabled.substring(0, 8) + "@example.test;;;\n");

        rows(id, "?status=ERROR").andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].rowNumber").value(3))
                .andExpect(jsonPath("$.content[0].errors[0].code").value("unknown-owner"));
        apply(id, "[]");

        assertThat(sql("SELECT owner_user_id FROM customer WHERE agency_id::text = :id", agencyA))
                .containsExactly(iam.userId(agencyA, invited));
    }

    @Test
    void anotherAgencyCanNeitherReadNorDriveAnImport() throws Exception {
        UUID id = ready(companies(1));

        rows(id, "").andExpect(status().isOk());
        mvc.perform(get(IMPORTS + "/" + id + "/rows").with(agency(agencyB))).andExpect(status().isNotFound());
        chooseMapping(agency(agencyB), id, List.of("NAME")).andExpect(status().isNotFound());
        confirm(agency(agencyB), id, "[]").andExpect(status().isNotFound());
        assertThat(customers(agencyB)).isZero();
    }

    @Test
    void theNewRoutesRequireDataImport() throws Exception {
        UUID id = ready(companies(1));
        for (String role : new String[] {"SALES", "OPERATIONS", "ACCOUNTANT"}) {
            JwtRequestPostProcessor token = agencyUser(agencyA, iam.createUser(agencyA, UserStatus.ACTIVE, role));
            mvc.perform(get(IMPORTS + "/" + id + "/rows").with(token)).andExpect(status().isForbidden());
            chooseMapping(token, id, List.of("NAME")).andExpect(status().isForbidden());
            confirm(token, id, "[]").andExpect(status().isForbidden());
        }
    }

    @Test
    void aPreviewThatChangedSinceItWasReadCannotBeConfirmed() throws Exception {
        UUID id = ready(companies(1));
        long seen = version(id);
        chooseMapping(agency(agencyA), id, proposed(agencyA, id)).andExpect(status().isAccepted());
        runner.runNow(100);

        mvc.perform(post(IMPORTS + "/" + id + "/confirm").with(agency(agencyA))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"version\":" + seen + "}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.type").value("urn:agencysuite:problem:stale-version"));
        assertThat(customers(agencyA)).isZero();
    }

    @Test
    void anOwnerDisabledAfterThePreviewPutsItsRowInError() throws Exception {
        String sub = iam.createUser(agencyA, UserStatus.ACTIVE, "SALES");
        String email = "user-" + sub.substring(0, 8) + "@example.test";
        UUID id = ready(HEADER + "Entreprise;Societe Fictive;;;;" + email + ";;;\n"
                + "Entreprise;Autre Fictive;;;;;;;\n");
        iam.disableUser(agencyA, sub);
        apply(id, "[]");

        rows(id, "?status=ERROR").andExpect(jsonPath("$.content[0].errors[0].code").value("unknown-owner"));
        assertThat(customers(agencyA)).isEqualTo(1);
    }

    @Test
    void thePurgeWaitsForAnApplicationInProgress() throws Exception {
        UUID id = ready(companies(150));
        apply(id, "[]");
        update("UPDATE background_task SET run_after = now() - interval '5 seconds' "
                + "WHERE type = 'IMPORT_PURGE' AND payload ->> 'jobId' = :id", id);
        update("UPDATE import_job SET expires_at = now() - interval '1 minute' WHERE id::text = :id", id);
        // La suite de l'application et la purge
        runner.runNow(100);

        read(agency(agencyA), id).andExpect(jsonPath("$.rowsImported").value(150));
        assertThat(customers(agencyA)).isEqualTo(150);
    }

    // ---- effacements et echecs

    @Test
    void cancellingAndPurgingEraseTheRowValuesAndKeepTheRest() throws Exception {
        UUID cancelled = ready(companies(2));
        mvc.perform(delete(IMPORTS + "/" + cancelled).with(agency(agencyA))).andExpect(status().isNoContent());
        UUID applied = ready(HEADER + "Entreprise;Autre Fictif;autre@example.test;;;;;;\nMartien;;;;;;;;\n");
        apply(applied, "[]");
        update("UPDATE background_task SET run_after = now() - interval '5 seconds' "
                + "WHERE type = 'IMPORT_PURGE' AND payload ->> 'jobId' = :id", applied);
        runner.runNow(100);

        for (UUID id : List.of(cancelled, applied)) {
            assertThat(sql("SELECT row_values::text FROM import_row WHERE job_id::text = :id", id)).hasSize(2)
                    .containsOnlyNulls();
        }
        rows(applied, "?status=IMPORTED").andExpect(jsonPath("$.content[0].createdId").isNotEmpty())
                .andExpect(jsonPath("$.content[0].values").doesNotExist());
        rows(applied, "?status=ERROR").andExpect(jsonPath("$.content[0].errors.length()").value(2));
    }

    private void lastAttempt(String type, UUID id) {
        update("UPDATE background_task SET attempts = max_attempts - 1, run_after = now() - interval '5 seconds' "
                + "WHERE type = '" + type + "' AND payload ->> 'jobId' = :id", id);
    }

    @Test
    void aScanThatNeverSucceedsFailsTheImport() throws Exception {
        FakeClamd.down();
        UUID id = upload(agencyA, companies(1));
        lastAttempt("IMPORT_SCAN", id);
        runner.runNow(100);

        read(agency(agencyA), id).andExpect(jsonPath("$.status").value("FAILED"))
                .andExpect(jsonPath("$.rejectionCode").value("import-scan-failed"));
        assertThat(auditActions(id)).containsExactly("IMPORT_STARTED", "IMPORT_FAILED");
        assertThat(fileStored(id)).isFalse();
    }

    @Test
    void aReadingThatNeverSucceedsFailsTheImport() throws Exception {
        UUID id = upload(agencyA, companies(1));
        runner.runNow(100);
        TenantContext.runAsAgency(new AgencyId(agencyA),
                () -> store.delete("agencies/" + agencyA + "/imports/" + id));
        lastAttempt("IMPORT_ANALYZE", id);
        runner.runNow(100);

        read(agency(agencyA), id).andExpect(jsonPath("$.status").value("FAILED"))
                .andExpect(jsonPath("$.rejectionCode").value("import-file-unreadable"));
        assertThat(auditActions(id)).containsExactly("IMPORT_STARTED", "IMPORT_FAILED");
    }

    @Test
    void aValidationThatNeverSucceedsFailsTheImport() throws Exception {
        UUID id = analyzed(agencyA, companies(1));
        TenantContext.runAsAgency(new AgencyId(agencyA),
                () -> store.delete("agencies/" + agencyA + "/imports/" + id));
        chooseMapping(agency(agencyA), id, proposed(agencyA, id)).andExpect(status().isAccepted());
        lastAttempt("IMPORT_VALIDATE", id);
        runner.runNow(100);

        read(agency(agencyA), id).andExpect(jsonPath("$.rejectionCode").value("import-validation-failed"));
        assertThat(auditActions(id)).containsExactly("IMPORT_STARTED", "IMPORT_FAILED");
    }

    @Test
    void anApplicationThatNeverSucceedsFailsAndKeepsWhatWasCreated() throws Exception {
        UUID id = ready(companies(2));
        confirm(agency(agencyA), id, "[]").andExpect(status().isAccepted());
        // Le bilan final ne peut pas etre ecrit : la tache echoue apres avoir cree les fiches
        update("UPDATE import_job SET rows_total = NULL WHERE id::text = :id", id);
        lastAttempt("IMPORT_APPLY", id);
        runner.runNow(100);

        read(agency(agencyA), id).andExpect(jsonPath("$.status").value("FAILED"))
                .andExpect(jsonPath("$.rejectionCode").value("import-apply-failed"))
                .andExpect(jsonPath("$.rowsImported").value(2));
        assertThat(customers(agencyA)).isEqualTo(2);
        assertThat(auditActions(id)).containsExactly("IMPORT_STARTED", "IMPORT_FAILED");
    }

    @Test
    void cancellingWhileATaskRunsKeepsTheImportCancelled() throws Exception {
        CountDownLatch arrived = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        FakeClamd.behaving(new Behavior.Gate(arrived, release));
        UUID id = upload(agencyA, companies(1));
        Thread worker = Thread.ofVirtual().start(() -> runner.runNow(1));

        assertThat(arrived.await(10, TimeUnit.SECONDS)).isTrue();
        mvc.perform(delete(IMPORTS + "/" + id).with(agency(agencyA))).andExpect(status().isNoContent());
        release.countDown();
        worker.join();
        runner.runNow(100);

        read(agency(agencyA), id).andExpect(jsonPath("$.status").value("CANCELLED"));
        assertThat(auditActions(id)).containsExactly("IMPORT_STARTED", "IMPORT_CANCELLED");
        assertThat(fileStored(id)).isFalse();
    }

    @Test
    void aBadFileNameOrAMissingLengthIsRefused() throws Exception {
        String body = mvc.perform(post(IMPORTS).param("entityType", "CUSTOMER").with(agency(agencyA))
                        .contentType(MediaType.APPLICATION_OCTET_STREAM)
                        .header("X-File-Name", FilesApi.encodeName("secret‮.csv")).content(utf8("Nom\nx\n")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("urn:agencysuite:problem:invalid-file-name"))
                .andReturn().getResponse().getContentAsString();
        ResponseEcho.assertNotEchoed(body, "secret");
        mvc.perform(post(IMPORTS).param("entityType", "CUSTOMER").with(agency(agencyA))
                        .contentType(MediaType.APPLICATION_OCTET_STREAM)
                        .header("X-File-Name", FilesApi.encodeName("clients.csv"))
                        .header(HttpHeaders.ACCEPT_LANGUAGE, "fr"))
                .andExpect(status().isLengthRequired())
                .andExpect(jsonPath("$.type").value("urn:agencysuite:problem:length-required"));
    }
}
