package ma.agencysuite.dataexchange.api;

import static ma.agencysuite.TestTokens.agency;
import static ma.agencysuite.TestTokens.agencyUser;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import jakarta.persistence.EntityManager;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import ma.agencysuite.dataexchange.domain.ImportEntityType;
import ma.agencysuite.dataexchange.infrastructure.ExportGate;
import ma.agencysuite.files.FakeClamd;
import ma.agencysuite.files.FilesApi;
import ma.agencysuite.files.FilesTest;
import ma.agencysuite.iam.IamTestData;
import ma.agencysuite.iam.domain.UserStatus;
import ma.agencysuite.platform.PlatformTestData;
import ma.agencysuite.shared.tasks.TaskRunnerAccess;
import ma.agencysuite.shared.tenant.TenantContext;
import ma.agencysuite.shared.export.InvalidExportFilterException;
import ma.agencysuite.supplier.SupplierExportApi;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFCellStyle;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.MessageSource;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Export Excel des quatre listes (etape 7, lot 7c) : memes lignes que l'ecran, titres du modele d'import, types de
 * cellules, droits, isolation, journal, un seul export a la fois et reimport. Donnees fictives uniquement. La limite de
 * lignes a son propre test ({@link ExportLimitApiTest}), car elle demande une configuration differente.
 */
@FilesTest
class ExportApiTest {

    private static final String EXPORTS = "/api/v1/exports";
    private static final String IMPORTS = "/api/v1/imports";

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
    @Autowired
    private ExportGate gate;
    @MockitoSpyBean
    private SupplierExportApi supplierExports;

    private final String suffix = PlatformTestData.randomSuffix();
    private UUID agencyA;
    private UUID agencyB;

    @BeforeEach
    void createTwoAgencies() {
        FakeClamd.clean();
        agencyA = data.createAgency("exp-a-" + suffix);
        agencyB = data.createAgency("exp-b-" + suffix);
    }

    @AfterEach
    void cleanUp() {
        FakeClamd.clean();
        data.deleteAgenciesWithSuffix(suffix);
    }

    // ---- memes lignes que l'ecran

    @Test
    void customersAreTheRowsOfTheScreenForTheSameFiltersAndSort() throws Exception {
        customer(agencyA, "Zeta Tours", "COMPANY", "zeta@example.test", "Fès", null);
        customer(agencyA, "Alpha Tours", "COMPANY", "alpha@example.test", "Rabat", null);
        customer(agencyA, "Beta Particulier", "INDIVIDUAL", "beta@example.test", "Fès", null);
        String archived = customer(agencyA, "Gamma Archive Tours", "COMPANY", "gamma@example.test", "Fès", null);
        mvc.perform(post("/api/v1/customers/" + archived + "/archive").with(agency(agencyA)))
                .andExpect(status().isOk());

        for (String query : List.of("", "?q=tours", "?type=COMPANY", "?archived=true", "?sort=-createdAt",
                "?q=tours&type=COMPANY&sort=-updatedAt", "?q=introuvable")) {
            assertThat(column(export(agency(agencyA), "/customers", query, "fr"), 1))
                    .as("export " + query).isEqualTo(screen("/api/v1/customers", query, "$.items[*].name"));
        }
        // Le filtre par defaut ne montre pas les archives
        assertThat(column(export(agency(agencyA), "/customers", "", "fr"), 1))
                .containsExactly("Alpha Tours", "Beta Particulier", "Zeta Tours");
    }

    @Test
    void travelersSuppliersAndRequestsAreTheRowsOfTheScreenToo() throws Exception {
        String customerId = customer(agencyA, "Client Fictif", "COMPANY", "client@example.test", "Fès", null);
        traveler(agencyA, "Tazi", "Lina", "2001-03-04", "lina@example.test", customerId);
        traveler(agencyA, "Alami", "Sara", null, "sara@example.test", null);
        traveler(agencyA, "Bennani", "Omar", null, "omar@example.test", null);
        supplier(agencyA, "HOTEL", "Hôtel Zeta", "Fès");
        supplier(agencyA, "GUIDE", "Guide Alpha", "Rabat");
        supplier(agencyA, "HOTEL", "Hôtel Beta", "Fès");
        request(agencyA, customerId, "Marrakech", "WHATSAPP", "1500.50");
        request(agencyA, customerId, "Agadir", "EMAIL", null);
        request(agencyA, customerId, "Essaouira", "PHONE", null);

        for (String query : List.of("", "?q=a", "?sort=-createdAt", "?archived=true")) {
            assertThat(column(export(agency(agencyA), "/travelers", query, "fr"), 0))
                    .as("voyageurs " + query).isEqualTo(screen("/api/v1/travelers", query, "$.items[*].lastName"));
        }
        for (String query : List.of("", "?q=hotel", "?type=HOTEL", "?city=fès", "?sort=-updatedAt")) {
            assertThat(column(export(agency(agencyA), "/suppliers", query, "fr"), 1))
                    .as("fournisseurs " + query).isEqualTo(screen("/api/v1/suppliers", query, "$.items[*].name"));
        }
        for (String query : List.of("", "?status=NEW", "?status=NEW&status=WON", "?channel=EMAIL", "?q=agadir",
                "?sort=departureDate", "?customerId=" + customerId)) {
            assertThat(column(export(agency(agencyA), "/requests", query, "fr"), 5))
                    .as("demandes " + query).isEqualTo(screen("/api/v1/requests", query, "$.items[*].destination"));
        }
    }

    // ---- titres, libelles, cellules

    @Test
    void titlesAreThoseOfTheImportTemplateInTheLanguageOfTheUser() throws Exception {
        for (String language : List.of("fr", "en", "ar")) {
            for (Map.Entry<String, String> list : Map.of("customers", "customers", "travelers", "travelers",
                    "suppliers", "suppliers").entrySet()) {
                byte[] template = mvc.perform(get(IMPORTS + "/templates/" + list.getKey()).with(agency(agencyA))
                                .header("Accept-Language", language))
                        .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
                List<String> expected = table(template).getFirst();
                // Le gerant a identity.read : toutes les colonnes du modele, dans le meme ordre
                assertThat(table(export(agency(agencyA), "/" + list.getKey(), "", language)).getFirst())
                        .as(list.getKey() + " " + language).isEqualTo(expected);
            }
        }
    }

    @Test
    void listsAreLabelledInTheLanguageOfTheUserNeverByTheirCode() throws Exception {
        String customerId = customer(agencyA, "Client Fictif", "COMPANY", "client@example.test", "Fès", null);
        request(agencyA, customerId, "Marrakech", "WHATSAPP", null);
        supplier(agencyA, "HOTEL", "Hôtel Fictif", "Fès");

        for (String language : List.of("fr", "en", "ar")) {
            Locale locale = Locale.forLanguageTag(language);
            List<String> customerRow = table(export(agency(agencyA), "/customers", "", language)).get(1);
            assertThat(customerRow.get(0)).isEqualTo(messages.getMessage("import.customer.type.COMPANY", null, locale));
            assertThat(customerRow.get(9)).isEqualTo(Locale.of("", "MA").getDisplayCountry(locale));
            assertThat(customerRow.get(10)).isEqualTo(Locale.of("fr").getDisplayLanguage(locale));
            assertThat(String.join("|", customerRow)).doesNotContain("COMPANY");

            List<String> requestRow = table(export(agency(agencyA), "/requests", "", language)).get(1);
            assertThat(requestRow.get(1)).isEqualTo(messages.getMessage("export.requests.status.NEW", null, locale));
            assertThat(requestRow.get(2)).isEqualTo(messages.getMessage("export.requests.channel.WHATSAPP", null,
                    locale));

            List<String> supplierRow = table(export(agency(agencyA), "/suppliers", "", language)).get(1);
            assertThat(supplierRow.get(0)).isEqualTo(messages.getMessage("import.supplier.type.HOTEL", null, locale));
        }
    }

    @Test
    void textsStayTextAndPhonesAreIntactAndDatesAndAmountsAreExact() throws Exception {
        String risky = "=1+1";
        customer(agencyA, risky, "COMPANY", "formule@example.test", "+Ville", "612345678");
        customer(agencyA, "-Tiret", "COMPANY", "tiret@example.test", "@Ville", null);
        String customerId = customer(agencyA, "Client Fictif", "COMPANY", "client@example.test", "Fès", null);
        traveler(agencyA, "Alami", "Sara", "2001-03-04", "sara@example.test", null);
        // Le MAD n'a que deux decimales : 16 chiffres significatifs, donc un texte exact (jamais arrondi)
        request(agencyA, customerId, "Marrakech", "WHATSAPP", "12345678901234.56");
        request(agencyA, customerId, "Agadir", "EMAIL", "1500.50");

        try (XSSFWorkbook workbook = open(export(agency(agencyA), "/customers", "?sort=-createdAt", "fr"))) {
            Sheet sheet = workbook.getSheetAt(0);
            Row formula = rowNamed(sheet, 1, risky);
            Cell name = formula.getCell(1);
            assertThat(name.getCellType()).isEqualTo(CellType.STRING);
            assertThat(name.getStringCellValue()).isEqualTo(risky);
            assertThat(((XSSFCellStyle) name.getCellStyle()).getQuotePrefixed()).isTrue();
            assertThat(formula.getCell(8).getStringCellValue()).isEqualTo("+Ville");
            Cell phone = formula.getCell(6);
            assertThat(phone.getCellType()).isEqualTo(CellType.STRING);
            assertThat(phone.getStringCellValue()).isEqualTo("+212612345678");
            assertThat(rowNamed(sheet, 1, "-Tiret").getCell(1).getCellType()).isEqualTo(CellType.STRING);
            assertThat(rowNamed(sheet, 1, "-Tiret").getCell(8).getStringCellValue()).isEqualTo("@Ville");
        }
        try (XSSFWorkbook workbook = open(export(agency(agencyA), "/travelers", "", "fr"))) {
            Cell birth = workbook.getSheetAt(0).getRow(1).getCell(5);
            assertThat(birth.getCellType()).isEqualTo(CellType.NUMERIC);
            assertThat(DateUtil.isCellDateFormatted(birth)).isTrue();
            assertThat(birth.getCellStyle().getDataFormatString()).isEqualTo("dd/mm/yyyy");
            assertThat(birth.getLocalDateTimeCellValue().toLocalDate()).isEqualTo(LocalDate.of(2001, 3, 4));
        }
        try (XSSFWorkbook workbook = open(export(agency(agencyA), "/requests", "?sort=-createdAt", "fr"))) {
            Sheet sheet = workbook.getSheetAt(0);
            assertThat(sheet.getRow(0).getCell(11).getStringCellValue()).isEqualTo(
                    messages.getMessage("export.requests.column.BUDGET_AMOUNT", null, Locale.FRENCH));
            // Le plus recent d'abord : Agadir (1500.5 exact, nombre), puis Marrakech (texte exact, jamais arrondi)
            assertThat(sheet.getRow(1).getCell(5).getStringCellValue()).isEqualTo("Agadir");
            assertThat(sheet.getRow(1).getCell(11).getCellType()).isEqualTo(CellType.NUMERIC);
            assertThat(sheet.getRow(1).getCell(11).getNumericCellValue()).isEqualTo(1500.5);
            assertThat(sheet.getRow(1).getCell(12).getStringCellValue()).isEqualTo("MAD");
            assertThat(sheet.getRow(2).getCell(5).getStringCellValue()).isEqualTo("Marrakech");
            assertThat(sheet.getRow(2).getCell(11).getCellType()).isEqualTo(CellType.STRING);
            assertThat(sheet.getRow(2).getCell(11).getStringCellValue()).isEqualTo("12345678901234.56");
        }
    }

    @Test
    void theOwnerIsTheMemberEmailForCustomersAndTheNameForRequests() throws Exception {
        String sub = UUID.randomUUID().toString();
        UUID owner = iam.createUser(agencyA, sub, UserStatus.ACTIVE, "SALES");
        String email = "user-" + sub.substring(0, 8) + "@example.test";
        String customerId = mvc.perform(post("/api/v1/customers").with(agency(agencyA))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"type\":\"COMPANY\",\"name\":\"Client "
                                + "Fictif\",\"ownerUserId\":\"" + owner + "\",\"confirmDuplicate\":true}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        UUID customer = UUID.fromString(JsonPath.read(customerId, "$.id"));
        mvc.perform(post("/api/v1/requests").with(agency(agencyA)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"customerId\":\"" + customer + "\",\"channel\":\"EMAIL\",\"ownerUserId\":\""
                                + owner + "\"}"))
                .andExpect(status().isCreated());

        assertThat(table(export(agency(agencyA), "/customers", "", "fr")).get(1).get(13)).isEqualTo(email);
        assertThat(table(export(agency(agencyA), "/requests", "", "fr")).get(1).get(4))
                .isEqualTo("Utilisateur " + sub.substring(0, 8));
        // Un membre desactive n'est plus dans l'annuaire : cellule vide, jamais un identifiant
        iam.disableUser(agencyA, sub);
        assertThat(table(export(agency(agencyA), "/customers", "", "fr")).get(1).get(13)).isEmpty();
        assertThat(table(export(agency(agencyA), "/requests", "", "fr")).get(1).get(4)).isEmpty();
    }

    // ---- droits

    @Test
    void anyMemberWhoSeesTheListCanExportItAndBirthColumnsNeedIdentityRead() throws Exception {
        traveler(agencyA, "Alami", "Sara", "2001-03-04", "sara@example.test", null);
        JwtRequestPostProcessor accountant = agencyUser(agencyA,
                iam.createUser(agencyA, UserStatus.ACTIVE, "ACCOUNTANT"));
        JwtRequestPostProcessor sales = agencyUser(agencyA, iam.createUser(agencyA, UserStatus.ACTIVE, "SALES"));

        List<String> full = table(export(agency(agencyA), "/travelers", "", "fr")).getFirst();
        List<String> withoutIdentity = table(export(accountant, "/travelers", "", "fr")).getFirst();
        assertThat(full).hasSize(15).contains("Date de naissance", "Lieu de naissance");
        assertThat(withoutIdentity).hasSize(13).doesNotContain("Date de naissance", "Lieu de naissance");
        assertThat(table(export(accountant, "/travelers", "", "fr")).get(1)).doesNotContain("04/03/2001", "2001-03-04");
        assertThat(table(export(sales, "/travelers", "", "fr")).getFirst()).isEqualTo(full);
        for (String list : List.of("customers", "suppliers", "requests")) {
            export(accountant, "/" + list, "", "fr");
        }
    }

    @Test
    void anUnknownUserIsRefusedLikeAnyOtherCall() throws Exception {
        JwtRequestPostProcessor unknown = agencyUser(agencyA, UUID.randomUUID().toString());
        for (String list : List.of("customers", "travelers", "suppliers", "requests")) {
            mvc.perform(get(EXPORTS + "/" + list).with(unknown)).andExpect(status().isForbidden());
        }
        mvc.perform(get(EXPORTS + "/customers")).andExpect(status().isUnauthorized());
    }

    @Test
    void anotherAgencyNeverExportsARowOfAgencyA() throws Exception {
        String customerId = customer(agencyA, "Client Secret A", "COMPANY", "secret@example.test", "Fès", null);
        traveler(agencyA, "Voyageur", "SecretA", null, null, customerId);
        supplier(agencyA, "HOTEL", "Fournisseur Secret A", "Fès");
        request(agencyA, customerId, "Destination Secrete A", "EMAIL", null);
        customer(agencyB, "Client B", "COMPANY", "b@example.test", "Rabat", null);

        for (String list : List.of("customers", "travelers", "suppliers", "requests")) {
            byte[] content = export(agency(agencyB), "/" + list, "", "fr");
            assertThat(table(content).stream().flatMap(List::stream).collect(Collectors.joining("|")))
                    .as(list).doesNotContain("Secret");
        }
        assertThat(table(export(agency(agencyB), "/customers", "", "fr"))).hasSize(2);
        assertThat(table(export(agency(agencyB), "/requests", "", "fr"))).hasSize(1);
        // Un identifiant de client d'une autre agence comme filtre : aucune ligne, jamais celles de A
        assertThat(table(export(agency(agencyB), "/requests", "?customerId=" + customerId, "fr"))).hasSize(1);
        assertThat(table(export(agency(agencyB), "/travelers", "?customerId=" + customerId, "fr"))).hasSize(1);
    }

    @Test
    void anInvalidParameterIsRefusedWithoutEchoingIt() throws Exception {
        for (String query : List.of("/customers?type=SECRET-VALUE", "/customers?sort=SECRET-VALUE",
                "/suppliers?type=SECRET-VALUE", "/requests?status=SECRET-VALUE", "/requests?channel=SECRET-VALUE",
                "/requests?sort=SECRET-VALUE", "/travelers?customerId=SECRET-VALUE",
                "/customers?q=" + "x".repeat(201))) {
            String body = mvc.perform(get(EXPORTS + query).with(agency(agencyA))).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.type").value("urn:agencysuite:problem:validation-failed"))
                    .andReturn().getResponse().getContentAsString();
            assertThat(body).doesNotContain("SECRET-VALUE");
        }
    }

    // ---- reponse

    @Test
    void theResponseIsAnAttachmentThatIsNeverCachedWithANameWithoutPersonalData() throws Exception {
        customer(agencyA, "Client Fictif", "COMPANY", "client@example.test", "Fès", null);
        String before = LocalDate.now(java.time.ZoneId.of("Africa/Casablanca")).toString();
        var response = mvc.perform(get(EXPORTS + "/customers").with(agency(agencyA)).queryParam("q", "Fictif"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("Content-Type",
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .andReturn().getResponse();
        String disposition = response.getHeader("Content-Disposition");
        String after = LocalDate.now(java.time.ZoneId.of("Africa/Casablanca")).toString();
        assertThat(disposition).matches("attachment; filename=\"clients-" + "(" + before + "|" + after + ")"
                + "\\.xlsx\"");
        assertThat(disposition).doesNotContain("Fictif");
        for (Map.Entry<String, String> list : Map.of("travelers", "voyageurs", "suppliers", "fournisseurs",
                "requests", "demandes").entrySet()) {
            String name = mvc.perform(get(EXPORTS + "/" + list.getKey()).with(agency(agencyA)))
                    .andReturn().getResponse().getHeader("Content-Disposition");
            assertThat(name).startsWith("attachment; filename=\"" + list.getValue() + "-");
        }
    }

    // ---- journal

    @Test
    void eachSuccessfulExportIsLoggedWithoutTheSearchedText() throws Exception {
        customer(agencyA, "Zorglub Voyages", "COMPANY", "client@example.test", "Fès", null);
        traveler(agencyA, "Alami", "Sara", "2001-03-04", null, null);
        JwtRequestPostProcessor accountant = agencyUser(agencyA,
                iam.createUser(agencyA, UserStatus.ACTIVE, "ACCOUNTANT"));

        export(agency(agencyA), "/customers", "?q=Zorglub", "fr");
        export(agency(agencyA), "/customers", "", "fr");
        export(agency(agencyA), "/travelers", "", "fr");
        export(accountant, "/travelers", "", "fr");
        mvc.perform(get(EXPORTS + "/customers?type=NOPE").with(agency(agencyA))).andExpect(status().isBadRequest());

        List<String> entries = audit(agencyA);
        assertThat(entries).containsExactlyInAnyOrder(
                "customers|1|true|false", "customers|1|false|false", "travelers|1|false|true",
                "travelers|1|false|false");
        assertThat(String.join("", auditDetails(agencyA))).doesNotContain("Zorglub").doesNotContain("Alami");
        assertThat(audit(agencyB)).isEmpty();
    }

    // ---- un seul export a la fois

    @Test
    void aSecondExportWaitsAtMostTenSecondsThenGets503WithRetryAfter() throws Exception {
        customer(agencyA, "Client Fictif", "COMPANY", "client@example.test", "Fès", null);
        try (ExportGate.Permit running = gate.tryEnter()) {
            assertThat(running).isNotNull();
            long start = System.nanoTime();
            ResultActions refused = mvc.perform(get(EXPORTS + "/customers").with(agency(agencyA)))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(header().string("Retry-After", "10"))
                    .andExpect(jsonPath("$.type").value("urn:agencysuite:problem:export-busy"))
                    .andExpect(jsonPath("$.retryAfterSeconds").value(10));
            long waited = (System.nanoTime() - start) / 1_000_000;
            assertThat(waited).as("attente en millisecondes").isBetween(9_500L, 20_000L);
            assertThat(refused.andReturn().getResponse().getContentAsString()).doesNotContain("Fictif");
        }
        // Les messages sont traduits en FR, AR et EN
        try (ExportGate.Permit running = gate.tryEnter()) {
            assertThat(running).isNotNull();
            for (String language : List.of("fr", "ar", "en")) {
                Locale locale = Locale.forLanguageTag(language);
                mvc.perform(get(EXPORTS + "/requests").with(agency(agencyA)).header("Accept-Language", language))
                        .andExpect(status().isServiceUnavailable())
                        .andExpect(jsonPath("$.title").value(messages.getMessage("problem.export-busy.title", null,
                                locale)))
                        .andExpect(jsonPath("$.detail").value(messages.getMessage("problem.export-busy.detail", null,
                                locale)));
            }
        }
        // La place rendue, l'export suivant passe
        assertThat(gate.isFree()).isTrue();
        export(agency(agencyA), "/customers", "", "fr");
    }

    @Test
    void theExportPlaceIsGivenBackAfterAnErrorInsideTheExport() throws Exception {
        doThrow(new IllegalStateException("panne simulee")).when(supplierExports)
                .export(any(SupplierExportApi.Filter.class), anyInt());

        // MockMvc relance l'exception non geree au lieu de la convertir en 500
        assertThatThrownBy(() -> mvc.perform(get(EXPORTS + "/suppliers").with(agency(agencyA))))
                .hasRootCauseInstanceOf(IllegalStateException.class);

        assertThat(gate.isFree()).isTrue();
        export(agency(agencyA), "/customers", "", "fr");
        assertThat(audit(agencyA)).containsExactly("customers|0|false|false");
    }

    @Test
    void anUnknownFilterValueFromAnotherCallerIsA400WithoutEchoInEveryLanguage() throws Exception {
        doThrow(new InvalidExportFilterException("type")).when(supplierExports)
                .export(any(SupplierExportApi.Filter.class), anyInt());

        for (String language : List.of("fr", "en", "ar")) {
            String body = mvc.perform(get(EXPORTS + "/suppliers").with(agency(agencyA))
                            .header("Accept-Language", language))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.type").value("urn:agencysuite:problem:validation-failed"))
                    .andExpect(jsonPath("$.errors[0].field").value("type"))
                    .andExpect(jsonPath("$.errors[0].code").value("INVALID_FORMAT"))
                    .andExpect(jsonPath("$.title").value(messages.getMessage(
                            "problemDetail.title.org.springframework.web.method.annotation."
                                    + "HandlerMethodValidationException", null, Locale.forLanguageTag(language))))
                    .andReturn().getResponse().getContentAsString();
            assertThat(body).doesNotContain("Filtre d'export");
        }
        assertThat(gate.isFree()).isTrue();
        assertThat(audit(agencyA)).isEmpty();
    }

    // ---- reimport

    @Test
    void anExportOfCustomersTravelersAndSuppliersImportsBackWithoutError() throws Exception {
        String customerId = customer(agencyA, "Entreprise =Formule", "COMPANY", "entreprise@example.test", "Fès",
                "612345678");
        String individual = customer(agencyA, "Particulier Fictif", "INDIVIDUAL", "particulier@example.test", "Rabat",
                null);
        String travelerOne = traveler(agencyA, "Alami", "Sara", "2001-03-04", "sara@example.test", customerId);
        String travelerTwo = traveler(agencyA, "-Bennani", "Omar", null, null, null);
        String supplierOne = supplier(agencyA, "HOTEL", "Hôtel +Fictif", "Fès");
        String supplierTwo = supplier(agencyA, "GUIDE", "Guide Fictif", "Rabat");

        // Les voyageurs d'abord : leur client doit encore etre actif a la relecture
        for (String language : List.of("fr", "en", "ar")) {
            byte[] travelers = export(agency(agencyA), "/travelers", "", language);
            archive("travelers", travelerOne, travelerTwo);
            assertRereadable(ImportEntityType.TRAVELER, travelers, 2);
            restore("travelers", travelerOne, travelerTwo);
        }
        for (String language : List.of("fr", "en", "ar")) {
            byte[] suppliers = export(agency(agencyA), "/suppliers", "", language);
            archive("suppliers", supplierOne, supplierTwo);
            assertRereadable(ImportEntityType.SUPPLIER, suppliers, 2);
            restore("suppliers", supplierOne, supplierTwo);
        }
        archive("travelers", travelerOne, travelerTwo);
        for (String language : List.of("fr", "en", "ar")) {
            byte[] customers = export(agency(agencyA), "/customers", "", language);
            archive("customers", customerId, individual);
            assertRereadable(ImportEntityType.CUSTOMER, customers, 2);
            restore("customers", customerId, individual);
        }
    }

    // ---- aides : donnees

    private String customer(UUID agencyId, String name, String type, String email, String city, String phone)
            throws Exception {
        String json = "{\"type\":\"" + type + "\",\"name\":\"" + name + "\",\"email\":\"" + email + "\",\"city\":\""
                + city + "\"," + (phone == null ? "" : "\"phone\":\"" + phone + "\",")
                + "\"preferredLocale\":\"fr\",\"country\":\"MA\",\"source\":\"WEBSITE\",\"confirmDuplicate\":true}";
        String body = mvc.perform(post("/api/v1/customers").with(agency(agencyId))
                        .contentType(MediaType.APPLICATION_JSON).content(json))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.id");
    }

    private String traveler(UUID agencyId, String lastName, String firstName, String birthDate, String email,
            String customerId) throws Exception {
        String json = "{\"lastName\":\"" + lastName + "\",\"firstName\":\"" + firstName + "\","
                + (birthDate == null ? "" : "\"birthDate\":\"" + birthDate + "\",\"birthPlace\":\"Meknes\",")
                + (email == null ? "" : "\"email\":\"" + email + "\",")
                + (customerId == null ? "" : "\"customerIds\":[\"" + customerId + "\"],")
                + "\"nationality\":\"MA\",\"gender\":\"FEMALE\",\"confirmDuplicate\":true}";
        String body = mvc.perform(post("/api/v1/travelers").with(agency(agencyId))
                        .contentType(MediaType.APPLICATION_JSON).content(json))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.id");
    }

    private String supplier(UUID agencyId, String type, String name, String city) throws Exception {
        String json = "{\"type\":\"" + type + "\",\"name\":\"" + name + "\",\"city\":\"" + city
                + "\",\"country\":\"MA\",\"defaultCurrency\":\"MAD\",\"confirmDuplicate\":true}";
        String body = mvc.perform(post("/api/v1/suppliers").with(agency(agencyId))
                        .contentType(MediaType.APPLICATION_JSON).content(json))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.id");
    }

    private void request(UUID agencyId, String customerId, String destination, String channel, String budget)
            throws Exception {
        String json = "{\"customerId\":\"" + customerId + "\",\"channel\":\"" + channel + "\",\"destination\":\""
                + destination + "\",\"departureDate\":\"2027-07-14\",\"adults\":2,\"children\":1,"
                + (budget == null ? "" : "\"budget\":{\"amount\":\"" + budget + "\",\"currency\":\"MAD\"},")
                + "\"description\":\"Besoin fictif\"}";
        mvc.perform(post("/api/v1/requests").with(agency(agencyId)).contentType(MediaType.APPLICATION_JSON)
                .content(json)).andExpect(status().isCreated());
    }

    private void archive(String list, String... ids) throws Exception {
        for (String id : ids) {
            mvc.perform(post("/api/v1/" + list + "/" + id + "/archive").with(agency(agencyA)))
                    .andExpect(status().isOk());
        }
    }

    private void restore(String list, String... ids) throws Exception {
        for (String id : ids) {
            mvc.perform(post("/api/v1/" + list + "/" + id + "/restore").with(agency(agencyA)))
                    .andExpect(status().isOk());
        }
    }

    // ---- aides : lecture

    private byte[] export(JwtRequestPostProcessor token, String path, String query, String language)
            throws Exception {
        return mvc.perform(get(EXPORTS + path + query).with(token).header("Accept-Language", language))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
    }

    /** Valeurs d'une colonne de l'ecran, dans l'ordre : la liste sur une page de 100. */
    private List<String> screen(String path, String query, String jsonPath) throws Exception {
        String separator = query.isEmpty() ? "?" : "&";
        String body = mvc.perform(get(path + query + separator + "size=100").with(agency(agencyA)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        List<String> values = JsonPath.read(body, jsonPath);
        return values;
    }

    private static XSSFWorkbook open(byte[] content) throws IOException {
        return new XSSFWorkbook(new ByteArrayInputStream(content));
    }

    private static List<String> column(byte[] content, int index) throws IOException {
        List<List<String>> table = table(content);
        return table.stream().skip(1).map(row -> row.get(index)).toList();
    }

    /** Toutes les lignes de la premiere feuille ; une date en ISO, un nombre en ecriture simple. */
    private static List<List<String>> table(byte[] content) throws IOException {
        try (XSSFWorkbook workbook = open(content)) {
            Sheet sheet = workbook.getSheetAt(0);
            int width = sheet.getRow(0).getLastCellNum();
            List<List<String>> table = new ArrayList<>();
            for (int index = 0; index <= sheet.getLastRowNum(); index++) {
                Row row = sheet.getRow(index);
                List<String> cells = new ArrayList<>();
                for (int column = 0; column < width; column++) {
                    cells.add(row == null ? "" : text(row.getCell(column)));
                }
                table.add(cells);
            }
            return table;
        }
    }

    private static String text(Cell cell) {
        if (cell == null) {
            return "";
        }
        return switch (cell.getCellType()) {
            case STRING -> cell.getStringCellValue();
            case NUMERIC -> DateUtil.isCellDateFormatted(cell)
                    ? cell.getLocalDateTimeCellValue().toLocalDate().toString()
                    : BigDecimal.valueOf(cell.getNumericCellValue()).stripTrailingZeros().toPlainString();
            default -> "";
        };
    }

    private static Row rowNamed(Sheet sheet, int column, String name) {
        for (Row row : sheet) {
            if (row.getCell(column) != null && name.equals(row.getCell(column).getStringCellValue())) {
                return row;
            }
        }
        throw new AssertionError("Ligne introuvable : " + name);
    }

    // ---- aides : journal

    @SuppressWarnings("unchecked")
    private List<String> audit(UUID agencyId) {
        return (List<String>) TenantContext.callAsPlatform(() -> transaction.execute(s -> entityManager
                .createNativeQuery("SELECT concat_ws('|', details ->> 'list', details ->> 'rows', "
                        + "details ->> 'searchActive', details ->> 'identityColumns') FROM audit_log "
                        + "WHERE action = 'DATA_EXPORTED' AND agency_id::text = :id")
                .setParameter("id", agencyId.toString()).getResultList()));
    }

    @SuppressWarnings("unchecked")
    private List<String> auditDetails(UUID agencyId) {
        return (List<String>) TenantContext.callAsPlatform(() -> transaction.execute(s -> entityManager
                .createNativeQuery("SELECT details::text FROM audit_log WHERE action = 'DATA_EXPORTED' "
                        + "AND agency_id::text = :id").setParameter("id", agencyId.toString()).getResultList()));
    }

    // ---- aides : reimport

    /** Depose le fichier exporte et verifie que chaque colonne est reconnue et chaque ligne valide. */
    private void assertRereadable(ImportEntityType type, byte[] workbook, int rows) throws Exception {
        String body = mvc.perform(post(IMPORTS).param("entityType", type.name()).with(agency(agencyA))
                        .contentType(MediaType.APPLICATION_OCTET_STREAM)
                        .header("X-File-Name", FilesApi.encodeName("export-fictif.xlsx")).content(workbook))
                .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
        UUID id = UUID.fromString(JsonPath.read(body, "$.id"));
        runner.runNow(100);
        runner.runNow(100);
        String analysed = mvc.perform(get(IMPORTS + "/" + id).with(agency(agencyA))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        List<String> proposed = JsonPath.read(analysed, "$.columns[*].field");
        assertThat(proposed).as("colonnes reconnues").hasSameSizeAs(type.fields()).doesNotContain("IGNORE");
        long version = ((Number) JsonPath.read(analysed, "$.version")).longValue();
        String mapping = proposed.stream().map(field -> "\"" + field + "\"")
                .collect(Collectors.joining(",", "[", "]"));
        mvc.perform(put(IMPORTS + "/" + id + "/mapping").with(agency(agencyA)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"version\":" + version + ",\"mapping\":" + mapping + "}"))
                .andExpect(status().isAccepted());
        runner.runNow(100);
        mvc.perform(get(IMPORTS + "/" + id).with(agency(agencyA))).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("READY"))
                .andExpect(jsonPath("$.rowsError").value(0))
                .andExpect(jsonPath("$.rowsValid").value(rows));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete(IMPORTS + "/" + id)
                .with(agency(agencyA))).andReturn();
    }
}
