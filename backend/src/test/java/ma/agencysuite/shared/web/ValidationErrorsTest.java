package ma.agencysuite.shared.web;

import static ma.agencysuite.ResponseEcho.assertNotEchoed;
import static ma.agencysuite.ResponseEcho.assertNotEchoedIgnoringCase;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import ma.agencysuite.TestTokens;
import ma.agencysuite.TestcontainersConfiguration;
import ma.agencysuite.platform.PlatformTestData;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Propriete {@code errors} des 400 {@code validation-failed} : un code stable par contrainte (table de
 * {@link ValidationErrors}), le chemin du champ dans le corps JSON, jamais la valeur recue ; type, titre
 * et detail traduits inchanges. Controleur de test {@link ValidationProbeController}.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class ValidationErrorsTest {

    private static final String PROBES = "/api/v1/test/validation-probes";

    /** Une valeur refusee pour chaque contrainte du corps de test. */
    private static final String EVERYTHING_WRONG = """
            {
              "title": "  ",
              "code": "SENTINEL-LONG",
              "ice": "SENTINEL",
              "email": "sentinel-at-nowhere",
              "phone": "SENTINEL-PHONE",
              "country": "SENTINELLAND",
              "currency": "SENTINEL",
              "label": {"fr": "SENTINEL-TEXT"},
              "count": 42,
              "birthDate": "2999-01-01",
              "negative": 5,
              "purchase": {"amount": "SENTINEL", "currency": "EUR"},
              "name": {"fr": "SENTINEL-NAME"},
              "contacts": [{"email": "ok@example.test"}, {"email": "sentinel-contact"}],
              "validFrom": "2027-06-30",
              "validTo": "2027-01-01",
              "classError": true
            }
            """;

    @Autowired
    private MockMvc mvc;
    @Autowired
    private PlatformTestData data;

    private final String suffix = PlatformTestData.randomSuffix();
    private UUID agency;

    @BeforeEach
    void createAgency() {
        agency = data.createAgency("validation-" + suffix);
    }

    @AfterEach
    void deleteTestAgencies() {
        data.deleteAgenciesWithSuffix(suffix);
    }

    @Test
    void givesOneStableCodePerConstraintWithTheJsonPathOfTheField() throws Exception {
        String body = postProbe(EVERYTHING_WRONG, "fr")
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value("urn:agencysuite:problem:validation-failed"))
                .andExpect(jsonPath("$.title").value("Données invalides"))
                .andExpect(jsonPath("$.detail").value("Un ou plusieurs champs sont manquants ou invalides."))
                .andReturn().getResponse().getContentAsString();

        // Ordre stable : erreur de l'objet entier, puis par champ.
        assertThat(errors(body)).containsExactly(
                "null:INVALID",
                "birthDate:INVALID_DATE",
                "code:TOO_LONG",
                "contacts[1].email:INVALID_EMAIL",
                "count:OUT_OF_RANGE",
                "country:INVALID_COUNTRY",
                "currency:INVALID_CURRENCY",
                "email:INVALID_EMAIL",
                "ice:INVALID_FORMAT",
                "label:INVALID_LOCALIZED_TEXT",
                "name.fr:TOO_LONG",
                "negative:INVALID",
                "periodOrdered:INVALID",
                "phone:INVALID_PHONE",
                "purchase.amount:INVALID_FORMAT",
                "title:REQUIRED");
        // L'erreur de classe garde la cle field, a null.
        Map<String, Object> classError = JsonPath.read(body, "$.errors[0]");
        assertThat(classError).containsKey("field").containsEntry("field", null).containsEntry("code", "INVALID");
    }

    @Test
    void neverEchoesTheReceivedValuesNorJavaDetails() throws Exception {
        String body = postProbe(EVERYTHING_WRONG, "fr").andExpect(status().isBadRequest())
                .andReturn().getResponse().getContentAsString();

        assertNotEchoedIgnoringCase(body, "sentinel", "2999");
        assertThat(body).doesNotContain("jakarta", "ma.agencysuite", "Probe", "numero de telephone invalide",
                "must", "regle de classe", "rejected");
    }

    @Test
    void tellsTooShortFromTooLong() throws Exception {
        String body = postProbe("""
                {"title": "Titre", "code": "a"}
                """, "fr").andExpect(status().isBadRequest()).andReturn().getResponse().getContentAsString();

        assertThat(errors(body)).containsExactly("code:TOO_SHORT");
    }

    @Test
    void reportsAMissingRequiredField() throws Exception {
        String body = postProbe("{}", "fr").andExpect(status().isBadRequest())
                .andReturn().getResponse().getContentAsString();

        assertThat(errors(body)).containsExactly("title:REQUIRED");
    }

    @Test
    void keepsTheTranslatedTitleAndDetailInArabicAndEnglish() throws Exception {
        postProbe(EVERYTHING_WRONG, "ar-MA")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").value("بيانات غير صالحة"))
                .andExpect(jsonPath("$.detail").value("حقل واحد أو أكثر مفقود أو غير صالح."))
                .andExpect(jsonPath("$.errors[1].code").value("INVALID_DATE"));
        postProbe(EVERYTHING_WRONG, "en")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").value("Invalid data"))
                .andExpect(jsonPath("$.detail").value("One or more fields are missing or invalid."))
                .andExpect(jsonPath("$.errors[1].code").value("INVALID_DATE"));
    }

    @Test
    void namesTheRefusedRequestParameters() throws Exception {
        String body = mvc.perform(asAgency(get(PROBES).param("q", "SENTINEL").param("size", "0")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("urn:agencysuite:problem:validation-failed"))
                .andExpect(jsonPath("$.title").value("Données invalides"))
                .andExpect(jsonPath("$.detail").value("Un ou plusieurs paramètres sont manquants ou invalides."))
                .andReturn().getResponse().getContentAsString();

        assertThat(errors(body)).containsExactly("q:TOO_LONG", "size:OUT_OF_RANGE");
        assertNotEchoedIgnoringCase(body, "sentinel");
        assertThat(body.toLowerCase()).doesNotContain("pagesize");
    }

    /**
     * Detail traduit des erreurs de parametres : depuis Spring 7.0.10, ResponseStatusException le
     * remplacait par sa raison anglaise « Validation failure », quelle que soit la langue.
     */
    @Test
    void translatesTheDetailOfARefusedParameterInFrenchArabicAndEnglish() throws Exception {
        String[][] expected = {
                {"fr", "Données invalides", "Un ou plusieurs paramètres sont manquants ou invalides."},
                {"ar-MA", "بيانات غير صالحة", "معامل واحد أو أكثر مفقود أو غير صالح."},
                {"en", "Invalid data", "One or more parameters are missing or invalid."}};
        for (String[] language : expected) {
            String body = mvc.perform(asAgency(get(PROBES).param("size", "101")
                            .header(HttpHeaders.ACCEPT_LANGUAGE, language[0])))
                    .andExpect(status().isBadRequest())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.type").value("urn:agencysuite:problem:validation-failed"))
                    .andExpect(jsonPath("$.title").value(language[1]))
                    .andExpect(jsonPath("$.detail").value(language[2]))
                    .andReturn().getResponse().getContentAsString();

            assertThat(errors(body)).containsExactly("size:OUT_OF_RANGE");
            assertNotEchoed(body, "101");
            assertThat(body).doesNotContain("Validation failure");
        }
    }

    @Test
    void acceptsAValidBodyAndValidParameters() throws Exception {
        postProbe("""
                {"title": "Titre", "code": "ab", "phone": "0661000000", "purchase": {"amount": "95.50"},
                 "name": {"fr": "Nom"}, "contacts": [{"email": "ok@example.test"}],
                 "validFrom": "2027-01-01", "validTo": "2027-01-01"}
                """, "fr").andExpect(status().isNoContent());
        mvc.perform(asAgency(get(PROBES).param("q", "ok").param("size", "25"))).andExpect(status().isOk());
    }

    @Test
    void leavesTheOtherStandardErrorsUnchanged() throws Exception {
        // Corps illisible : malformed-request, sans errors.
        postProbe("{\"title\": ", "fr")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("urn:agencysuite:problem:malformed-request"))
                .andExpect(jsonPath("$.title").value("Requête illisible"))
                .andExpect(jsonPath("$.errors").doesNotExist());
        // Parametre non convertible : validation-failed traduit (correctif TypeMismatchException), sans errors.
        mvc.perform(asAgency(get(PROBES).param("size", "abc")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("urn:agencysuite:problem:validation-failed"))
                .andExpect(jsonPath("$.detail")
                        .value("Un ou plusieurs paramètres de la requête ont une valeur non reconnue ou un format invalide."))
                .andExpect(jsonPath("$.errors").doesNotExist());
        // Methode non prise en charge : 405 au format RFC 9457.
        mvc.perform(asAgency(put(PROBES).contentType(MediaType.APPLICATION_JSON).content("{}")))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(405))
                .andExpect(jsonPath("$.errors").doesNotExist());
    }

    private ResultActions postProbe(String json, String language) throws Exception {
        return mvc.perform(asAgency(post(PROBES)
                .header(HttpHeaders.ACCEPT_LANGUAGE, language)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json)));
    }

    private MockHttpServletRequestBuilder asAgency(MockHttpServletRequestBuilder request) {
        return request.with(TestTokens.agency(agency));
    }

    /** {@code errors} sous la forme « champ:code », dans l'ordre de la reponse. */
    private static List<String> errors(String body) {
        List<Map<String, Object>> errors = JsonPath.read(body, "$.errors");
        return errors.stream().map(error -> error.get("field") + ":" + error.get("code")).toList();
    }
}
