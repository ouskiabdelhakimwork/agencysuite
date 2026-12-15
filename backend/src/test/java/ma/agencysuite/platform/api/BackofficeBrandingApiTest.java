package ma.agencysuite.platform.api;

import static ma.agencysuite.ResponseEcho.assertNotEchoedIgnoringCase;
import static ma.agencysuite.TestTokens.agency;
import static ma.agencysuite.TestTokens.platform;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.util.List;
import java.util.UUID;
import ma.agencysuite.iam.AuditTestData;
import ma.agencysuite.platform.BrandingTest;
import ma.agencysuite.platform.LogoImages;
import ma.agencysuite.platform.PlatformTestData;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * Back-office : l'éditeur lit l'identité visuelle d'une agence et modifie ses couleurs (US-108), jamais son logo (le
 * chiffrement du logo exige un périmètre agence). Il ne touche que l'agence choisie ; un utilisateur d'agence reçoit 403.
 */
@BrandingTest
class BackofficeBrandingApiTest {

    private static final String PROBLEM = "urn:agencysuite:problem:";
    private static final String BLUE_AND_NAVY = "{\"primary\": \"#1f5fad\", \"secondary\": \"#10213a\"}";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private PlatformTestData data;
    @Autowired
    private AuditTestData audit;

    private final String suffix = PlatformTestData.randomSuffix();
    private UUID agencyA;
    private UUID agencyB;

    @BeforeEach
    void createTwoAgencies() {
        agencyA = data.createAgency("bo-brand-a-" + suffix);
        agencyB = data.createAgency("bo-brand-b-" + suffix);
    }

    @AfterEach
    void deleteTestAgencies() {
        data.deleteAgenciesWithSuffix(suffix);
    }

    @Test
    void theEditorReadsTheBrandingOfAnAgency() throws Exception {
        mvc.perform(get(branding(agencyA)).with(platform()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.primary").value(Matchers.nullValue()))
                .andExpect(jsonPath("$.logoVersion").value(Matchers.nullValue()));

        putColors(platform(), agencyA, BLUE_AND_NAVY).andExpect(status().isOk());

        mvc.perform(get(branding(agencyA)).with(platform()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.primary").value("#1F5FAD"))
                .andExpect(jsonPath("$.primaryText").value("#FFFFFF"))
                .andExpect(jsonPath("$.secondary").value("#10213A"))
                .andExpect(jsonPath("$.secondaryText").value("#FFFFFF"));
    }

    @Test
    void theEditorChangesTheColoursOfTheChosenAgencyAndOnlyThatOne() throws Exception {
        putColors(platform(), agencyA, BLUE_AND_NAVY)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.primary").value("#1F5FAD"));

        mvc.perform(get(branding(agencyB)).with(platform()))
                .andExpect(jsonPath("$.primary").value(Matchers.nullValue()))
                .andExpect(jsonPath("$.secondary").value(Matchers.nullValue()));
        // Vu depuis les agences : A a ses nouvelles couleurs, B garde le thème du produit
        mvc.perform(get("/api/v1/me/branding").with(agency(agencyA)))
                .andExpect(jsonPath("$.primary").value("#1F5FAD"))
                .andExpect(jsonPath("$.secondary").value("#10213A"));
        mvc.perform(get("/api/v1/me/branding").with(agency(agencyB)))
                .andExpect(jsonPath("$.primary").value(Matchers.nullValue()));
    }

    @Test
    void theColourRulesAreTheSameAsForTheAgency() throws Exception {
        String body = putColors(platform(), agencyA, "{\"primary\": \"#ffff00\", \"secondary\": \"#10213A\"}")
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.type").value(PROBLEM + "brand-color-too-light"))
                .andReturn().getResponse().getContentAsString();
        assertNotEchoedIgnoringCase(body, "#ffff00");

        putColors(platform(), agencyA, "{\"primary\": \"#zzz\", \"secondary\": \"#10213A\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value(PROBLEM + "validation-failed"))
                .andExpect(jsonPath("$.errors[?(@.field=='primary')].code").value("INVALID_FORMAT"));
        putColors(platform(), agencyA, "{\"primary\": \"#1F5FAD\", \"secondary\": null}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[?(@.field=='colorsTogether')].code").value("INVALID"));

        mvc.perform(get(branding(agencyA)).with(platform()))
                .andExpect(jsonPath("$.primary").value(Matchers.nullValue()));
    }

    @Test
    void theEditorCanGoBackToTheProductTheme() throws Exception {
        putColors(platform(), agencyA, BLUE_AND_NAVY).andExpect(status().isOk());

        putColors(platform(), agencyA, "{\"primary\": null, \"secondary\": null}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.primary").value(Matchers.nullValue()))
                .andExpect(jsonPath("$.secondary").value(Matchers.nullValue()));
    }

    @Test
    void theEditorChangeIsAuditedWithThePlatformActor() throws Exception {
        putColors(platform(), agencyA, BLUE_AND_NAVY).andExpect(status().isOk());

        List<AuditTestData.Row> rows = audit.entries(agencyA).stream()
                .filter(row -> row.action().equals("AGENCY_BRANDING_UPDATED")).toList();

        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).actorType()).isEqualTo("PLATFORM_USER");
        assertThat(rows.get(0).entityType()).isEqualTo("AGENCY");
        assertThat(rows.get(0).entityId()).isEqualTo(agencyA.toString());
        assertThat((String) JsonPath.read(rows.get(0).details(), "$.newPrimary")).isEqualTo("#1F5FAD");
        assertThat(audit.entries(agencyB)).extracting(AuditTestData.Row::action)
                .doesNotContain("AGENCY_BRANDING_UPDATED");
    }

    @Test
    void aUserOfAnAgencyIsForbiddenOnEveryBackofficeCall() throws Exception {
        for (UUID target : List.of(agencyA, agencyB)) {
            mvc.perform(get(branding(target)).with(agency(agencyA))).andExpect(status().isForbidden());
            putColors(agency(agencyA), target, BLUE_AND_NAVY).andExpect(status().isForbidden());
        }
        mvc.perform(get("/api/v1/me/branding").with(agency(agencyA)))
                .andExpect(jsonPath("$.primary").value(Matchers.nullValue()));
    }

    @Test
    void anUnknownAgencyIsNotFound() throws Exception {
        UUID unknown = UUID.randomUUID();

        mvc.perform(get(branding(unknown)).with(platform()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.type").value(PROBLEM + "not-found"));
        putColors(platform(), unknown, BLUE_AND_NAVY).andExpect(status().isNotFound());
    }

    @Test
    void theBackofficeHasNoLogoCall() throws Exception {
        // Un logo déposé par le gérant de l'agence A
        mvc.perform(put("/api/v1/me/branding/logo").with(agency(agencyA))
                .contentType(MediaType.APPLICATION_OCTET_STREAM).content(LogoImages.png(300, 300, false)))
                .andExpect(status().isOk());
        String logo = branding(agencyA) + "/logo";

        mvc.perform(get(logo).with(platform())).andExpect(status().is4xxClientError());
        mvc.perform(put(logo).with(platform()).contentType(MediaType.APPLICATION_OCTET_STREAM)
                .content(LogoImages.png(100, 100, false))).andExpect(status().is4xxClientError());
        mvc.perform(delete(logo).with(platform())).andExpect(status().is4xxClientError());

        mvc.perform(get("/api/v1/me/branding").with(agency(agencyA)))
                .andExpect(jsonPath("$.logoVersion").value(1));
        // L'éditeur voit seulement la version du logo, jamais son contenu
        mvc.perform(get(branding(agencyA)).with(platform()))
                .andExpect(jsonPath("$.logoVersion").value(1));
    }

    // ---- appels

    private static String branding(UUID agencyId) {
        return "/api/v1/backoffice/agencies/" + agencyId + "/branding";
    }

    private ResultActions putColors(RequestPostProcessor user, UUID agencyId, String json) throws Exception {
        return mvc.perform(put(branding(agencyId) + "/colors").with(user).contentType(MediaType.APPLICATION_JSON)
                .content(json));
    }
}
