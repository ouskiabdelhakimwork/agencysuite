package ma.agencysuite.dataexchange.api;

import static ma.agencysuite.TestTokens.agency;
import static ma.agencysuite.TestTokens.agencyUser;
import static ma.agencysuite.dataexchange.ImportSamples.utf8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.persistence.EntityManager;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import javax.sql.DataSource;
import ma.agencysuite.TestTokens;
import ma.agencysuite.crm.TravelerImportApi;
import ma.agencysuite.files.FakeClamd;
import ma.agencysuite.files.FilesApi;
import ma.agencysuite.files.FilesTest;
import ma.agencysuite.iam.IamApi;
import ma.agencysuite.iam.IamTestData;
import ma.agencysuite.iam.application.CurrentUserResolver;
import ma.agencysuite.iam.domain.UserStatus;
import ma.agencysuite.platform.PlatformTestData;
import ma.agencysuite.shared.security.CurrentUser;
import ma.agencysuite.shared.security.PermissionCode;
import ma.agencysuite.shared.tasks.TaskRunnerAccess;
import ma.agencysuite.shared.tenant.TenantContext;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Import des voyageurs (etape 7, lot 7b1), taches executees a la main. Aucun role n'a {@code data.import} sans
 * {@code identity.read} : la permission est retiree par des espions sur la lecture des droits, pour la requete
 * ({@link CurrentUserResolver}) comme pour la tache ({@link IamApi}). Donnees fictives uniquement.
 */
@FilesTest
class TravelerImportApiTest {

    private static final String IMPORTS = "/api/v1/imports";
    private static final String HEADER = "Nom;Prénom;Nom en arabe;Prénom en arabe;Sexe;Date de naissance;"
            + "Lieu de naissance;Nationalité;E-mail;Téléphone;Client\n";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private PlatformTestData data;
    @Autowired
    private IamTestData iam;
    @Autowired
    private TaskRunnerAccess runner;
    @Autowired
    private TransactionTemplate transaction;
    @Autowired
    private EntityManager entityManager;
    @Autowired
    private DataSource dataSource;
    @MockitoSpyBean
    private CurrentUserResolver resolver;
    @MockitoSpyBean
    private IamApi members;
    @MockitoSpyBean
    private TravelerImportApi travelers;

    private final Set<String> requestsWithoutIdentity = ConcurrentHashMap.newKeySet();
    private final Set<UUID> tasksWithoutIdentity = ConcurrentHashMap.newKeySet();
    private final Set<String> requestsWithoutWrite = ConcurrentHashMap.newKeySet();
    private final Set<UUID> tasksWithoutWrite = ConcurrentHashMap.newKeySet();
    private final String suffix = PlatformTestData.randomSuffix();
    private UUID agencyA;
    private UUID agencyB;

    @BeforeEach
    void createTwoAgencies() {
        FakeClamd.clean();
        agencyA = data.createAgency("imt-a-" + suffix);
        agencyB = data.createAgency("imt-b-" + suffix);
        doAnswer(invocation -> {
            @SuppressWarnings("unchecked")
            Optional<CurrentUser> real = (Optional<CurrentUser>) invocation.callRealMethod();
            String sub = invocation.<String>getArgument(0);
            Optional<CurrentUser> user = requestsWithoutIdentity.contains(sub)
                    ? real.map(TravelerImportApiTest::withoutIdentity)
                    : real;
            return requestsWithoutWrite.contains(sub) ? user.map(TravelerImportApiTest::withoutWrite) : user;
        }).when(resolver).resolveAgencyUser(any());
        doAnswer(invocation -> {
            @SuppressWarnings("unchecked")
            Optional<CurrentUser> real = (Optional<CurrentUser>) invocation.callRealMethod();
            UUID member = invocation.<UUID>getArgument(0);
            Optional<CurrentUser> user = tasksWithoutIdentity.contains(member)
                    ? real.map(TravelerImportApiTest::withoutIdentity)
                    : real;
            return tasksWithoutWrite.contains(member) ? user.map(TravelerImportApiTest::withoutWrite) : user;
        }).when(members).findActiveMember(any());
    }

    @AfterEach
    void cleanUp() {
        FakeClamd.clean();
        data.deleteAgenciesWithSuffix(suffix);
    }

    // ---- validation

    @Test
    void eachFieldFollowsItsRules() throws Exception {
        createCustomer(agencyA, "Client Fictif", "client@example.test", "001111111111111");
        createCustomer(agencyA, "Jumeau Un", "jumeau@example.test", null);
        createCustomer(agencyA, "Jumeau Deux", "jumeau@example.test", null);
        String archived = createCustomer(agencyA, "Ancien Client", "ancien@example.test", null);
        mvc.perform(post("/api/v1/customers/" + archived + "/archive").with(agency(agencyA)))
                .andExpect(status().isOk());
        createCustomer(agencyB, "Autre Agence", "ailleurs@example.test", null);

        UUID id = ready(agencyA, HEADER
                + "Alami;Sara;العلمي;سارة;F;04/03/2001;Meknes;MAR;sara@example.test;612345678;CLIENT@example.test\n"
                + "Bennani;Omar;;;ذكر;1985-02-03;;Espagne;;;001111111111111\n"
                + "Tazi;Lina;;;Non précisé;;;ma;;;\n"
                + ";;العلمي;سارة;;;;;;;\n"
                + "Un;Format;;;;03/04/01;;;;;\n"
                + "Deux;Format;;;;3 avril 2001;;;;;\n"
                + "Trois;Format;;;;36983;;;;;\n"
                + "Quatre;Format;;;;31/02/2001;;;;;\n"
                + "Cinq;Valeur;;;x;01/01/2999;;Nullepart;pas-un-email;12;\n"
                + "Six;Valeur;;;;01/01/1900;;;;;\n"
                + "Sept;Client;;;;;;;;;inconnu@example.test\n"
                + "Huit;Client;;;;;;;;;ancien@example.test\n"
                + "Neuf;Client;;;;;;;;;jumeau@example.test\n"
                + "Dix;Client;;;;;;;;;ailleurs@example.test\n");

        assertThat(errorsByRow(id)).containsOnly(
                Map.entry(5, Set.of("LAST_NAME:REQUIRED", "FIRST_NAME:REQUIRED")),
                Map.entry(6, Set.of("BIRTH_DATE:invalid-date-format")),
                Map.entry(7, Set.of("BIRTH_DATE:invalid-date-format")),
                Map.entry(8, Set.of("BIRTH_DATE:invalid-date-format")),
                Map.entry(9, Set.of("BIRTH_DATE:invalid-date-format")),
                Map.entry(10, Set.of("GENDER:unknown-value", "BIRTH_DATE:INVALID_DATE", "NATIONALITY:INVALID_COUNTRY",
                        "EMAIL:INVALID_EMAIL", "PHONE:INVALID_PHONE")),
                Map.entry(11, Set.of("BIRTH_DATE:INVALID")),
                Map.entry(12, Set.of("CUSTOMER:unknown-customer")),
                Map.entry(13, Set.of("CUSTOMER:customer-archived")),
                Map.entry(14, Set.of("CUSTOMER:ambiguous-customer")),
                Map.entry(15, Set.of("CUSTOMER:unknown-customer")));
        read(agency(agencyA), id).andExpect(jsonPath("$.rowsValid").value(3))
                .andExpect(jsonPath("$.createdBy").value(author().toString()));

        apply(id, "[]");

        read(agency(agencyA), id).andExpect(jsonPath("$.status").value("DONE"))
                .andExpect(jsonPath("$.rowsImported").value(3));
        // 04/03/2001 est le 4 mars, jamais le 3 avril
        assertThat(sql("SELECT concat_ws('|', birth_date, gender, nationality, phone, first_name_ar) FROM traveler "
                + "WHERE agency_id::text = :id AND last_name = 'Alami'", agencyA))
                .containsExactly("2001-03-04|FEMALE|MA|+212612345678|سارة");
        assertThat(sql("SELECT concat_ws('|', birth_date, gender, nationality) FROM traveler "
                + "WHERE agency_id::text = :id AND last_name = 'Bennani'", agencyA))
                .containsExactly("1985-02-03|MALE|ES");
        assertThat(sql("SELECT t.last_name FROM customer_traveler l JOIN traveler t ON t.id = l.traveler_id "
                + "WHERE l.agency_id::text = :id ORDER BY t.last_name", agencyA)).containsExactly("Alami", "Bennani");
        assertThat(sql("SELECT details ->> 'entityType' FROM audit_log WHERE entity_id = :id", id))
                .containsOnly("TRAVELER").hasSize(2);
    }

    @Test
    void excelDateCellsAreConvertedInBothDateSystemsAndPlainNumbersAreNot() throws Exception {
        LocalDate born = LocalDate.of(1990, 5, 14);
        for (boolean date1904 : new boolean[] {false, true}) {
            long serial = ChronoUnit.DAYS.between(
                    date1904 ? LocalDate.of(1904, 1, 1) : LocalDate.of(1899, 12, 30), born);
            byte[] workbook = workbook(date1904, serial);
            UUID id = upload(agencyA, "voyageurs-fictifs.xlsx", workbook);
            runner.runNow(100);
            runner.runNow(100);
            read(agency(agencyA), id).andExpect(jsonPath("$.columns[2].samples[0]").value("1990-05-14"));
            chooseProposedMapping(id);

            rows(agency(agencyA), id, "").andExpect(jsonPath("$.content[0].status").value("VALID"))
                    .andExpect(jsonPath("$.content[0].values.BIRTH_DATE").value("1990-05-14"))
                    .andExpect(jsonPath("$.content[0].values.NOTES").value("1990-05-14"))
                    .andExpect(jsonPath("$.content[1].errors[0].code").value("invalid-date-format"));
        }
    }

    @Test
    void duplicatesFollowTheRuleOfTheEntryAndStayInTheAgency() throws Exception {
        createTraveler(agencyA, "Connu", "Nadia", "1980-01-02", "nadia@example.test");
        createTraveler(agencyB, "Ailleurs", "Karim", "1975-05-05", "karim@example.test");

        UUID id = ready(agencyA, HEADER
                + "CONNU;nadia;;;;02/01/1980;;;;;\n"
                + "Connu;Nadia;;;;;;;;;\n"
                + "Autre;Personne;;;;;;;NADIA@example.test;;\n"
                + "Ailleurs;Karim;;;;05/05/1975;;;karim@example.test;0612000001;\n"
                + "Ailleurs;Karim;;;;05/05/1975;;;;;\n"
                + "Encore;Une;;;;;;;;+212612000001;\n");

        read(agency(agencyA), id).andExpect(jsonPath("$.rowsValid").value(2))
                .andExpect(jsonPath("$.rowsDuplicate").value(4));
        rows(agency(agencyA), id, "?status=DUPLICATE")
                .andExpect(jsonPath("$.content[0].duplicate.records[0].name").value("Connu Nadia"))
                .andExpect(jsonPath("$.content[0].duplicate.records[0].birthDate").doesNotExist())
                .andExpect(jsonPath("$.content[1].duplicate.records[0].name").value("Connu Nadia"))
                .andExpect(jsonPath("$.content[2].duplicate.records.length()").value(0))
                .andExpect(jsonPath("$.content[2].duplicate.rows[0]").value(5))
                .andExpect(jsonPath("$.content[3].duplicate.rows[0]").value(5));
    }

    // ---- identity.read

    @Test
    void withoutIdentityReadBirthFieldsAreNeitherMappedNorShown() throws Exception {
        String sub = TestTokens.managerSub(agencyA);
        String csv = HEADER + "Fictif;Adam;;;;14/05/1990;Meknes;;;;\n";
        String otherSub = iam.createUser(agencyA, UserStatus.ACTIVE, "MANAGER");
        JwtRequestPostProcessor other = agencyUser(agencyA, otherSub);
        requestsWithoutIdentity.add(otherSub);

        UUID id = ready(agencyA, csv);
        read(agency(agencyA), id).andExpect(jsonPath("$.columns[5].samples[0]").value("14/05/1990"));
        read(other, id).andExpect(jsonPath("$.columns[5].samples.length()").value(0))
                .andExpect(jsonPath("$.columns[0].samples.length()").value(0));
        rows(other, id, "").andExpect(jsonPath("$.content[0].values.LAST_NAME").value("Fictif"))
                .andExpect(jsonPath("$.content[0].values.BIRTH_DATE").doesNotExist())
                .andExpect(jsonPath("$.content[0].values.BIRTH_PLACE").doesNotExist());

        requestsWithoutIdentity.add(sub);
        List<String> proposed = proposed(id);
        chooseMapping(id, proposed).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("urn:agencysuite:problem:import-field-not-allowed"))
                .andExpect(jsonPath("$.fields[0]").value("BIRTH_DATE"))
                .andExpect(jsonPath("$.fields[1]").value("BIRTH_PLACE"));

        // Ignorer ces colonnes faute de droit n'efface pas la correspondance pour les imports suivants
        List<String> allowed = proposed.stream()
                .map(field -> field.startsWith("BIRTH_") ? "IGNORE" : field)
                .toList();
        chooseMapping(id, allowed).andExpect(status().isAccepted());
        runner.runNow(100);
        apply(id, "[]");
        requestsWithoutIdentity.remove(sub);

        UUID next = upload(agencyA, "suivant-fictif.csv", utf8(csv));
        runner.runNow(100);
        runner.runNow(100);
        assertThat(proposed(next)).contains("BIRTH_DATE", "BIRTH_PLACE");
    }

    @Test
    void aRightLostAfterThePreviewIsCheckedByCrmInTheTask() throws Exception {
        UUID id = ready(agencyA, HEADER
                + "Fictif;Avec;;;;14/05/1990;;;;;\n"
                + "Fictif;Sans;;;;;;;;;\n");
        tasksWithoutIdentity.add(author());

        apply(id, "[]");

        read(agency(agencyA), id).andExpect(jsonPath("$.status").value("DONE"))
                .andExpect(jsonPath("$.rowsImported").value(1));
        assertThat(errorsByRow(id)).containsOnly(Map.entry(2, Set.of("BIRTH_DATE:permission-denied")));
        assertThat(sql("SELECT first_name FROM traveler WHERE agency_id::text = :id", agencyA))
                .containsExactly("Sans");
    }

    @Test
    void importingTravelersRequiresCrmWriteFromTheUploadAndInEachPacket() throws Exception {
        requestsWithoutWrite.add(TestTokens.managerSub(agencyA));
        mvc.perform(post(IMPORTS).param("entityType", "TRAVELER").with(agency(agencyA))
                        .contentType(MediaType.APPLICATION_OCTET_STREAM)
                        .header("X-File-Name", FilesApi.encodeName("voyageurs-fictifs.csv"))
                        .content(utf8(HEADER + "Fictif;Adam;;;;;;;;;\n")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.type").value("urn:agencysuite:problem:permission-denied"))
                .andExpect(jsonPath("$.permission").value("crm.write"));
        mvc.perform(get(IMPORTS).with(agency(agencyA))).andExpect(jsonPath("$.totalElements").value(0));
        requestsWithoutWrite.clear();

        // Droit perdu apres l'apercu : la tache s'arrete sans rien creer
        UUID id = ready(agencyA, HEADER + "Fictif;Adam;;;;;;;;;\n");
        tasksWithoutWrite.add(author());
        apply(id, "[]");

        assertThat(sql("SELECT status || ':' || rejection_code || ':' || rows_imported FROM import_job "
                + "WHERE id::text = :id", id)).containsExactly("FAILED:importer-not-allowed:0");
        assertThat(sql("SELECT first_name FROM traveler WHERE agency_id::text = :id", agencyA)).isEmpty();
    }

    @Test
    void importingTravelersRequiresIdentityReadFromTheUpload() throws Exception {
        requestsWithoutIdentity.add(TestTokens.managerSub(agencyA));
        byte[] csv = utf8(HEADER + "Fictif;Adam;;;;;;;;;\n");

        mvc.perform(post(IMPORTS).param("entityType", "TRAVELER").with(agency(agencyA))
                        .contentType(MediaType.APPLICATION_OCTET_STREAM).header("Accept-Language", "en")
                        .header("X-File-Name", FilesApi.encodeName("voyageurs-fictifs.csv")).content(csv))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.type").value("urn:agencysuite:problem:permission-denied"))
                .andExpect(jsonPath("$.permission").value("identity.read"))
                .andExpect(jsonPath("$.detail").value(
                        "Your role does not grant the identity.read permission required for this operation."));
        mvc.perform(get(IMPORTS).with(agency(agencyA))).andExpect(jsonPath("$.totalElements").value(0));

        // Les types sans champ d'identite ne la demandent pas
        mvc.perform(post(IMPORTS).param("entityType", "CUSTOMER").with(agency(agencyA))
                        .contentType(MediaType.APPLICATION_OCTET_STREAM)
                        .header("X-File-Name", FilesApi.encodeName("clients-fictifs.csv"))
                        .content(utf8("Type;Nom\nParticulier;Fictif\n")))
                .andExpect(status().isAccepted());
    }

    // ---- application, isolation

    @Test
    void anUnexpectedFailureOfOneRowDoesNotStopTheOthersAndOneConnectionIsHeld() throws Exception {
        UUID id = ready(agencyA, HEADER
                + "Fictif;Premier;;;;;;;;;\n"
                + "Fictif;Casse;;;;;;;;;\n"
                + "Fictif;Dernier;;;;;;;;;\n");
        HikariDataSource pool = dataSource.unwrap(HikariDataSource.class);
        List<Integer> connections = new ArrayList<>();
        doAnswer(invocation -> {
            connections.add(pool.getHikariPoolMXBean().getActiveConnections());
            if ("Casse".equals(invocation.<TravelerImportApi.TravelerImport>getArgument(0).firstName())) {
                throw new IllegalStateException("Panne simulee");
            }
            return invocation.callRealMethod();
        }).when(travelers).create(any(), anyBoolean());

        apply(id, "[]");

        read(agency(agencyA), id).andExpect(jsonPath("$.status").value("DONE"))
                .andExpect(jsonPath("$.rowsImported").value(2))
                .andExpect(jsonPath("$.rowsError").value(1));
        assertThat(errorsByRow(id)).containsOnly(Map.entry(3, Set.of("null:import-row-failed")));
        assertThat(sql("SELECT first_name FROM traveler WHERE agency_id::text = :id ORDER BY first_name", agencyA))
                .containsExactly("Dernier", "Premier");
        assertThat(connections).containsExactly(1, 1, 1);
    }

    @Test
    void anotherAgencySeesNoImportAndTheTemplateRequiresDataImport() throws Exception {
        UUID id = ready(agencyA, HEADER + "Fictif;Adam;;;;;;;;;\n");

        read(agency(agencyB), id).andExpect(status().isNotFound());
        rows(agency(agencyB), id, "").andExpect(status().isNotFound());
        mvc.perform(get(IMPORTS).with(agency(agencyB))).andExpect(jsonPath("$.totalElements").value(0));

        mvc.perform(get(IMPORTS + "/templates/travelers").with(agency(agencyA))).andExpect(status().isOk());
        JwtRequestPostProcessor sales = agencyUser(agencyA, iam.createUser(agencyA, UserStatus.ACTIVE, "SALES"));
        mvc.perform(get(IMPORTS + "/templates/travelers").with(sales)).andExpect(status().isForbidden());
    }

    // ---- aides

    private static CurrentUser withoutIdentity(CurrentUser user) {
        Set<PermissionCode> permissions = EnumSet.noneOf(PermissionCode.class);
        permissions.addAll(user.permissions());
        permissions.remove(PermissionCode.IDENTITY_READ);
        return new CurrentUser(user.userId(), permissions);
    }

    private static CurrentUser withoutWrite(CurrentUser user) {
        Set<PermissionCode> permissions = EnumSet.noneOf(PermissionCode.class);
        permissions.addAll(user.permissions());
        permissions.remove(PermissionCode.CRM_WRITE);
        return new CurrentUser(user.userId(), permissions);
    }

    private UUID author() {
        return iam.userId(agencyA, TestTokens.managerSub(agencyA));
    }

    /** Une ligne avec une cellule au format date, une ligne avec le meme numero sans format. */
    private static byte[] workbook(boolean date1904, long serial) throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            if (date1904) {
                workbook.getCTWorkbook().getWorkbookPr().setDate1904(true);
            }
            CellStyle date = workbook.createCellStyle();
            date.setDataFormat(workbook.createDataFormat().getFormat("dd/mm/yyyy"));
            Sheet sheet = workbook.createSheet("Voyageurs");
            Row header = sheet.createRow(0);
            header.createCell(0).setCellValue("Nom");
            header.createCell(1).setCellValue("Prénom");
            header.createCell(2).setCellValue("Date de naissance");
            header.createCell(3).setCellValue("Notes");
            for (int i = 1; i <= 2; i++) {
                Row row = sheet.createRow(i);
                row.createCell(0).setCellValue("Fictif");
                row.createCell(1).setCellValue("Ligne" + i);
                row.createCell(2).setCellValue((double) serial);
            }
            sheet.getRow(1).getCell(2).setCellStyle(date);
            sheet.getRow(1).createCell(3).setCellValue((double) serial);
            sheet.getRow(1).getCell(3).setCellStyle(date);
            workbook.write(out);
            return out.toByteArray();
        }
    }

    private UUID upload(UUID agencyId, String fileName, byte[] content) throws Exception {
        String body = mvc.perform(post(IMPORTS).param("entityType", "TRAVELER").with(agency(agencyId))
                        .contentType(MediaType.APPLICATION_OCTET_STREAM)
                        .header("X-File-Name", FilesApi.encodeName(fileName)).content(content))
                .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
        return UUID.fromString(JsonPath.read(body, "$.id"));
    }

    private UUID ready(UUID agencyId, String csv) throws Exception {
        UUID id = upload(agencyId, "voyageurs-fictifs.csv", utf8(csv));
        runner.runNow(100);
        runner.runNow(100);
        chooseProposedMapping(id);
        return id;
    }

    private void chooseProposedMapping(UUID id) throws Exception {
        chooseMapping(id, proposed(id)).andExpect(status().isAccepted());
        runner.runNow(100);
        read(agency(agencyA), id).andExpect(jsonPath("$.status").value("READY"));
    }

    private List<String> proposed(UUID id) throws Exception {
        String body = read(agency(agencyA), id).andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.columns[*].field");
    }

    private ResultActions chooseMapping(UUID id, List<String> mapping) throws Exception {
        String json = mapping.stream().map(field -> "\"" + field + "\"").collect(Collectors.joining(",", "[", "]"));
        return mvc.perform(put(IMPORTS + "/" + id + "/mapping").with(agency(agencyA))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"version\":" + version(id) + ",\"mapping\":" + json + "}"));
    }

    private void apply(UUID id, String forceRows) throws Exception {
        mvc.perform(post(IMPORTS + "/" + id + "/confirm").with(agency(agencyA)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":" + version(id) + ",\"forceRows\":" + forceRows + "}"))
                .andExpect(status().isAccepted());
        runner.runNow(100);
    }

    private ResultActions read(JwtRequestPostProcessor token, UUID id) throws Exception {
        return mvc.perform(get(IMPORTS + "/" + id).with(token));
    }

    private ResultActions rows(JwtRequestPostProcessor token, UUID id, String query) throws Exception {
        return mvc.perform(get(IMPORTS + "/" + id + "/rows" + query).with(token));
    }

    private Map<Integer, Set<String>> errorsByRow(UUID id) throws Exception {
        String body = rows(agency(agencyA), id, "?status=ERROR&size=100").andReturn().getResponse()
                .getContentAsString();
        List<Map<String, Object>> content = JsonPath.read(body, "$.content");
        return content.stream().collect(Collectors.toMap(row -> (Integer) row.get("rowNumber"),
                row -> ((List<?>) row.get("errors")).stream()
                        .map(error -> ((Map<?, ?>) error).get("field") + ":" + ((Map<?, ?>) error).get("code"))
                        .collect(Collectors.toSet())));
    }

    private String createCustomer(UUID agencyId, String name, String email, String ice) throws Exception {
        String json = "{\"type\":\"COMPANY\",\"name\":\"" + name + "\",\"email\":\"" + email + "\","
                + (ice == null ? "" : "\"ice\":\"" + ice + "\",") + "\"confirmDuplicate\":true}";
        String body = mvc.perform(post("/api/v1/customers").with(agency(agencyId))
                        .contentType(MediaType.APPLICATION_JSON).content(json))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.id");
    }

    private void createTraveler(UUID agencyId, String lastName, String firstName, String birthDate, String email)
            throws Exception {
        mvc.perform(post("/api/v1/travelers").with(agency(agencyId)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"lastName\":\"" + lastName + "\",\"firstName\":\"" + firstName
                                + "\",\"birthDate\":\"" + birthDate + "\",\"email\":\"" + email + "\"}"))
                .andExpect(status().isCreated());
    }

    private long version(UUID id) {
        return this.<Number>sql("SELECT version FROM import_job WHERE id::text = :id", id).getFirst().longValue();
    }

    @SuppressWarnings("unchecked")
    private <T> List<T> sql(String query, UUID id) {
        return TenantContext.callAsPlatform(() -> transaction.execute(s -> (List<T>) entityManager
                .createNativeQuery(query).setParameter("id", id.toString()).getResultList()));
    }
}
