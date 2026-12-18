package ma.agencysuite.dataexchange.api;

import static ma.agencysuite.TestTokens.agency;
import static ma.agencysuite.TestTokens.agencyUser;
import static ma.agencysuite.dataexchange.ImportSamples.utf8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import jakarta.persistence.EntityManager;
import java.io.ByteArrayInputStream;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import ma.agencysuite.TestTokens;
import ma.agencysuite.iam.IamApi;
import ma.agencysuite.iam.application.CurrentUserResolver;
import ma.agencysuite.shared.security.CurrentUser;
import ma.agencysuite.shared.security.PermissionCode;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import ma.agencysuite.dataexchange.domain.SupplierCodes;
import ma.agencysuite.files.FakeClamd;
import ma.agencysuite.files.FilesApi;
import ma.agencysuite.files.FilesTest;
import ma.agencysuite.iam.IamTestData;
import ma.agencysuite.iam.domain.UserStatus;
import ma.agencysuite.platform.PlatformTestData;
import ma.agencysuite.shared.i18n.SupportedLocale;
import ma.agencysuite.shared.tasks.TaskRunnerAccess;
import ma.agencysuite.shared.tenant.TenantContext;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.MessageSource;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;

/** Import des fournisseurs (etape 7, lot 7b2), taches executees a la main. Donnees fictives uniquement. */
@FilesTest
class SupplierImportApiTest {

    private static final String IMPORTS = "/api/v1/imports";
    private static final String HEADER = "Type;Nom;ICE;E-mail;Téléphone;Nom du contact;Adresse;Ville;Pays;"
            + "Devise par défaut;Conditions de paiement;Notes\n";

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
    private MessageSource messages;

    @MockitoSpyBean
    private CurrentUserResolver resolver;
    @MockitoSpyBean
    private IamApi members;

    private final Set<String> requestsWithoutWrite = ConcurrentHashMap.newKeySet();
    private final Set<UUID> tasksWithoutWrite = ConcurrentHashMap.newKeySet();
    private final String suffix = PlatformTestData.randomSuffix();
    private UUID agencyA;
    private UUID agencyB;

    @BeforeEach
    void createTwoAgencies() {
        FakeClamd.clean();
        agencyA = data.createAgency("ims-a-" + suffix);
        agencyB = data.createAgency("ims-b-" + suffix);
        doAnswer(invocation -> {
            @SuppressWarnings("unchecked")
            Optional<CurrentUser> real = (Optional<CurrentUser>) invocation.callRealMethod();
            return requestsWithoutWrite.contains(invocation.<String>getArgument(0))
                    ? real.map(SupplierImportApiTest::withoutWrite)
                    : real;
        }).when(resolver).resolveAgencyUser(any());
        doAnswer(invocation -> {
            @SuppressWarnings("unchecked")
            Optional<CurrentUser> real = (Optional<CurrentUser>) invocation.callRealMethod();
            return tasksWithoutWrite.contains(invocation.<UUID>getArgument(0))
                    ? real.map(SupplierImportApiTest::withoutWrite)
                    : real;
        }).when(members).findActiveMember(any());
    }

    /** Aucun role n'a {@code data.import} sans {@code supplier.write} : le droit est retire par les espions. */
    private static CurrentUser withoutWrite(CurrentUser user) {
        Set<PermissionCode> permissions = EnumSet.noneOf(PermissionCode.class);
        permissions.addAll(user.permissions());
        permissions.remove(PermissionCode.SUPPLIER_WRITE);
        return new CurrentUser(user.userId(), permissions);
    }

    @Test
    void importingSuppliersRequiresSupplierWriteFromTheUploadAndInEachPacket() throws Exception {
        requestsWithoutWrite.add(TestTokens.managerSub(agencyA));
        mvc.perform(post(IMPORTS).param("entityType", "SUPPLIER").with(agency(agencyA))
                        .contentType(MediaType.APPLICATION_OCTET_STREAM)
                        .header("X-File-Name", FilesApi.encodeName("fournisseurs-fictifs.csv"))
                        .content(utf8(HEADER + "Guide;Fictif Un;;;;;;;;;;\n")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.type").value("urn:agencysuite:problem:permission-denied"))
                .andExpect(jsonPath("$.permission").value("supplier.write"));
        mvc.perform(get(IMPORTS).with(agency(agencyA))).andExpect(jsonPath("$.totalElements").value(0));
        requestsWithoutWrite.clear();

        // Droit perdu apres l'apercu : la tache s'arrete sans rien creer
        UUID id = ready(HEADER + "Guide;Fictif Deux;;;;;;;;;;\n");
        tasksWithoutWrite.add(iam.userId(agencyA, TestTokens.managerSub(agencyA)));
        apply(id, "[]");

        assertThat(sql("SELECT status || ':' || rejection_code || ':' || rows_imported FROM import_job "
                + "WHERE id::text = :id", id)).containsExactly("FAILED:importer-not-allowed:0");
        assertThat(sql("SELECT name FROM supplier WHERE agency_id::text = :id", agencyA)).isEmpty();
    }

    @AfterEach
    void cleanUp() {
        FakeClamd.clean();
        data.deleteAgenciesWithSuffix(suffix);
    }

    @Test
    void eachFieldFollowsTheRulesOfTheEntry() throws Exception {
        UUID id = ready(HEADER
                + "Hôtel;Fictif Complet;001111111111111;CONTACT@example.test;612345678;Sara;1 rue Fictive;Fès;"
                + "Espagne;EUR;30 jours;Note\n"
                + "riad;Fictif Minimal;;;;;;;;;;\n"
                + ";;;;;;;;;;;\n"
                + ";;;;;;;Fès;;;;\n"
                + "Château;Fictif Type;;;;;;;;;;\n"
                + "Guide;Fictif Devise;;;;;;;;eur;;\n"
                + "Guide;Fictif Devise Inconnue;;;;;;;;ZZZ;;\n"
                + "Guide;Fictif Divers;123;pas-un-email;12;;;;Nullepart;;;\n");

        assertThat(errorsByRow(id)).containsOnly(
                Map.entry(5, Set.of("TYPE:REQUIRED", "NAME:REQUIRED")),
                Map.entry(6, Set.of("TYPE:unknown-value")),
                Map.entry(7, Set.of("DEFAULT_CURRENCY:INVALID_CURRENCY")),
                Map.entry(8, Set.of("DEFAULT_CURRENCY:INVALID_CURRENCY")),
                Map.entry(9, Set.of("ICE:INVALID_FORMAT", "EMAIL:INVALID_EMAIL", "PHONE:INVALID_PHONE",
                        "COUNTRY:INVALID_COUNTRY")));

        apply(id, "[]");

        read(agency(agencyA), id).andExpect(jsonPath("$.status").value("DONE"))
                .andExpect(jsonPath("$.rowsImported").value(2));
        assertThat(sql("SELECT concat_ws('|', type, ice, email, phone, contact_name, city, country, "
                + "default_currency, payment_terms) FROM supplier WHERE agency_id::text = :id ORDER BY name", agencyA))
                .containsExactly("HOTEL|001111111111111|contact@example.test|+212612345678|Sara|Fès|ES|EUR|30 jours",
                        "RIAD|MA|MAD");
        assertThat(sql("SELECT details ->> 'entityType' FROM audit_log WHERE entity_id = :id", id))
                .containsOnly("SUPPLIER").hasSize(2);
    }

    @Test
    void everyTypeIsRecognisedByItsLabelInTheThreeLanguages() throws Exception {
        StringBuilder csv = new StringBuilder(HEADER);
        int rows = 0;
        for (SupportedLocale language : SupportedLocale.values()) {
            Locale locale = language.locale();
            for (String code : SupplierCodes.TYPES) {
                csv.append(messages.getMessage("import.supplier.type." + code, null, locale))
                        .append(";Fictif ").append(rows++).append(";;;;;;;;;;\n");
            }
        }

        UUID id = ready(csv.toString());

        read(agency(agencyA), id).andExpect(jsonPath("$.rowsValid").value(rows));
        apply(id, "[]");
        assertThat(sql("SELECT type || ':' || count(*) FROM supplier WHERE agency_id::text = :id GROUP BY type",
                agencyA)).containsExactlyInAnyOrderElementsOf(
                        SupplierCodes.TYPES.stream().map(code -> code + ":3").toList());
    }

    @Test
    void duplicatesAreSearchedInTheAgencyAndInTheFileAndListedByIdentifier() throws Exception {
        String zeta = createSupplier(agencyA, "Zeta Fictif", "partage@example.test");
        String alpha = createSupplier(agencyA, "Alpha Fictif", "partage@example.test");
        createSupplier(agencyB, "Ailleurs Fictif", "ailleurs@example.test");

        UUID id = ready(HEADER
                + "Guide;Nouveau;;PARTAGE@example.test;;;;;;;;\n"
                + "Guide;Autre Agence;;ailleurs@example.test;0612000001;;;;;;;\n"
                + "Guide;Meme Telephone;;;+212612000001;;;;;;;\n"
                + "Guide;Zeta Fictif;;;;;;;;;;\n");

        read(agency(agencyA), id).andExpect(jsonPath("$.rowsValid").value(2))
                .andExpect(jsonPath("$.rowsDuplicate").value(2));
        String body = rows(agency(agencyA), id, "?status=DUPLICATE").andReturn().getResponse().getContentAsString();
        List<String> records = JsonPath.read(body, "$.content[0].duplicate.records[*].id");
        assertThat(records).containsExactlyElementsOf(List.of(zeta, alpha).stream().sorted().toList());
        assertThat(JsonPath.<Integer>read(body, "$.content[1].duplicate.rows[0]")).isEqualTo(3);
        assertThat(JsonPath.<List<String>>read(body, "$.content[1].duplicate.records[*].id")).isEmpty();

        // Forcer un doublon le cree malgre tout ; l'autre est saute
        apply(id, "[2]");
        read(agency(agencyA), id).andExpect(jsonPath("$.rowsImported").value(3));
    }

    @Test
    void theTemplateIsTranslatedAndReservedToDataImportAndAnotherAgencySeesNoImport() throws Exception {
        UUID id = ready(HEADER + "Guide;Fictif;;;;;;;;;;\n");

        read(agency(agencyB), id).andExpect(status().isNotFound());
        rows(agency(agencyB), id, "").andExpect(status().isNotFound());
        mvc.perform(get(IMPORTS).with(agency(agencyB))).andExpect(jsonPath("$.totalElements").value(0));

        for (String language : new String[] {"fr", "ar", "en"}) {
            Locale locale = Locale.of(language);
            byte[] template = mvc.perform(get(IMPORTS + "/templates/suppliers").with(agency(agencyA))
                            .header("Accept-Language", language))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
            try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(template))) {
                XSSFSheet sheet = workbook.getSheetAt(0);
                // Titres seuls, aucune donnee
                assertThat(sheet.getPhysicalNumberOfRows()).isEqualTo(1);
                assertThat(sheet.getRow(0).getCell(0).getStringCellValue())
                        .isEqualTo(messages.getMessage("import.supplier.column.TYPE", null, locale));
                assertThat(sheet.getDataValidations()).singleElement().satisfies(validation -> assertThat(
                        validation.getValidationConstraint().getExplicitListValues()).containsExactlyElementsOf(
                                SupplierCodes.TYPES.stream()
                                        .map(code -> messages.getMessage("import.supplier.type." + code, null, locale))
                                        .toList()));
            }
        }
        JwtRequestPostProcessor sales = agencyUser(agencyA, iam.createUser(agencyA, UserStatus.ACTIVE, "SALES"));
        mvc.perform(get(IMPORTS + "/templates/suppliers").with(sales)).andExpect(status().isForbidden());
    }

    // ---- aides

    private String createSupplier(UUID agencyId, String name, String email) throws Exception {
        String body = mvc.perform(post("/api/v1/suppliers").with(agency(agencyId))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"type\":\"GUIDE\",\"name\":\"" + name
                                + "\",\"email\":\"" + email + "\",\"confirmDuplicate\":true}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.id");
    }

    /** Depot, analyse, puis validation avec la correspondance proposee. */
    private UUID ready(String csv) throws Exception {
        String body = mvc.perform(post(IMPORTS).param("entityType", "SUPPLIER").with(agency(agencyA))
                        .contentType(MediaType.APPLICATION_OCTET_STREAM)
                        .header("X-File-Name", FilesApi.encodeName("fournisseurs-fictifs.csv")).content(utf8(csv)))
                .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
        UUID id = UUID.fromString(JsonPath.read(body, "$.id"));
        runner.runNow(100);
        runner.runNow(100);
        List<String> proposed = JsonPath.read(read(agency(agencyA), id).andReturn().getResponse().getContentAsString(),
                "$.columns[*].field");
        assertThat(proposed).hasSize(12).doesNotContain("IGNORE");
        String mapping = proposed.stream().map(field -> "\"" + field + "\"")
                .collect(Collectors.joining(",", "[", "]"));
        mvc.perform(put(IMPORTS + "/" + id + "/mapping").with(agency(agencyA)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":" + version(id) + ",\"mapping\":" + mapping + "}"))
                .andExpect(status().isAccepted());
        runner.runNow(100);
        read(agency(agencyA), id).andExpect(jsonPath("$.status").value("READY"));
        return id;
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

    private long version(UUID id) {
        return this.<Number>sql("SELECT version FROM import_job WHERE id::text = :id", id).getFirst().longValue();
    }

    @SuppressWarnings("unchecked")
    private <T> List<T> sql(String query, UUID id) {
        return TenantContext.callAsPlatform(() -> transaction.execute(s -> (List<T>) entityManager
                .createNativeQuery(query).setParameter("id", id.toString()).getResultList()));
    }
}
