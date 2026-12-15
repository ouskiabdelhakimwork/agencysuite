package ma.agencysuite.platform.api;

import static ma.agencysuite.ResponseEcho.assertNotEchoed;
import static ma.agencysuite.ResponseEcho.assertNotEchoedIgnoringCase;
import static ma.agencysuite.TestTokens.agency;
import static ma.agencysuite.TestTokens.agencyUser;
import static ma.agencysuite.TestTokens.agencyWithoutOrganization;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import ma.agencysuite.iam.AuditTestData;
import ma.agencysuite.iam.IamTestData;
import ma.agencysuite.iam.domain.UserStatus;
import ma.agencysuite.platform.BrandingTest;
import ma.agencysuite.platform.LogoImages;
import ma.agencysuite.platform.PlatformTestData;
import ma.agencysuite.shared.crypto.AgencyScopeViolationException;
import ma.agencysuite.shared.crypto.EncryptedObjectStore;
import ma.agencysuite.shared.storage.ObjectKeys;
import ma.agencysuite.shared.storage.ObjectStorage;
import ma.agencysuite.shared.tenant.AgencyId;
import ma.agencysuite.shared.tenant.TenantContext;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * Identité visuelle de l'agence courante (US-108) : lecture ouverte à tout utilisateur de l'agence, modification réservée
 * à {@code settings.manage}, couleurs et logo, cache, journal, isolation entre agences. Toutes les images sont
 * construites en mémoire.
 */
@BrandingTest
class MeBrandingApiTest {

    private static final String BRANDING = "/api/v1/me/branding";
    private static final String COLORS = BRANDING + "/colors";
    private static final String LOGO = BRANDING + "/logo";
    private static final String PROBLEM = "urn:agencysuite:problem:";

    private static final String BLUE_AND_NAVY = "{\"primary\": \"#1f5fad\", \"secondary\": \"#10213a\"}";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private PlatformTestData data;
    @Autowired
    private IamTestData iam;
    @Autowired
    private AuditTestData audit;
    @Autowired
    private ObjectStorage storage;
    @Autowired
    private EncryptedObjectStore encrypted;

    private final String suffix = PlatformTestData.randomSuffix();
    private UUID agencyA;
    private UUID agencyB;

    @BeforeEach
    void createTwoAgencies() {
        agencyA = data.createAgency("brand-a-" + suffix);
        agencyB = data.createAgency("brand-b-" + suffix);
    }

    @AfterEach
    void deleteTestAgencies() {
        data.deleteAgenciesWithSuffix(suffix);
    }

    // ---- couleurs

    @Test
    void aNewAgencyKeepsTheProductTheme() throws Exception {
        mvc.perform(get(BRANDING).with(agency(agencyA)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.primary").value(Matchers.nullValue()))
                .andExpect(jsonPath("$.primaryText").value(Matchers.nullValue()))
                .andExpect(jsonPath("$.secondary").value(Matchers.nullValue()))
                .andExpect(jsonPath("$.secondaryText").value(Matchers.nullValue()))
                .andExpect(jsonPath("$.logoVersion").value(Matchers.nullValue()));
    }

    @Test
    void theManagerSetsTheColoursStoredInUpperCaseWithTheirTextColours() throws Exception {
        putColors(agency(agencyA), BLUE_AND_NAVY)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.primary").value("#1F5FAD"))
                .andExpect(jsonPath("$.primaryText").value("#FFFFFF"))
                .andExpect(jsonPath("$.secondary").value("#10213A"))
                .andExpect(jsonPath("$.secondaryText").value("#FFFFFF"))
                .andExpect(jsonPath("$.logoVersion").value(Matchers.nullValue()));

        mvc.perform(get(BRANDING).with(agency(agencyA)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.primary").value("#1F5FAD"))
                .andExpect(jsonPath("$.secondary").value("#10213A"));
    }

    @Test
    void theTextColourIsBlackOnALightSecondaryColour() throws Exception {
        putColors(agency(agencyA), "{\"primary\": \"#1F5FAD\", \"secondary\": \"#F5E663\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.secondaryText").value("#000000"))
                .andExpect(jsonPath("$.primaryText").value("#FFFFFF"));
    }

    @Test
    void aLightSecondaryColourIsNeverRefused() throws Exception {
        putColors(agency(agencyA), "{\"primary\": \"#1F5FAD\", \"secondary\": \"#FFFFFF\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.secondary").value("#FFFFFF"))
                .andExpect(jsonPath("$.secondaryText").value("#000000"));
    }

    @Test
    void aPrimaryColourTooLightIsRefusedWithoutEchoingIt() throws Exception {
        putColors(agency(agencyA), BLUE_AND_NAVY).andExpect(status().isOk());

        String body = putColors(agency(agencyA), "{\"primary\": \"#ffff00\", \"secondary\": \"#10213A\"}")
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.type").value(PROBLEM + "brand-color-too-light"))
                .andExpect(jsonPath("$.field").value("primary"))
                .andExpect(jsonPath("$.title").value("Couleur principale trop claire"))
                .andReturn().getResponse().getContentAsString();

        assertNotEchoedIgnoringCase(body, "#ffff00");
        mvc.perform(get(BRANDING).with(agency(agencyA))).andExpect(jsonPath("$.primary").value("#1F5FAD"));
    }

    @Test
    void theThresholdIsThreeToOneOnWhite() throws Exception {
        putColors(agency(agencyA), "{\"primary\": \"#949494\", \"secondary\": \"#10213A\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.primary").value("#949494"));

        putColors(agency(agencyA), "{\"primary\": \"#959595\", \"secondary\": \"#10213A\"}")
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.type").value(PROBLEM + "brand-color-too-light"));
    }

    @ParameterizedTest(name = "« {0} » est refusé")
    @ValueSource(strings = {"rouge-zzz-12", "#FFF", "1F5FAD", "#GGGGGG", "#1F5FADFF", " #1F5FAD", ""})
    void anInvalidFormatIsRefusedWithTheFieldNamedAndNoEcho(String value) throws Exception {
        String body = putColors(agency(agencyA), "{\"primary\": \"" + value + "\", \"secondary\": \"#10213A\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value(PROBLEM + "validation-failed"))
                .andExpect(jsonPath("$.errors[?(@.field=='primary')].code").value("INVALID_FORMAT"))
                .andReturn().getResponse().getContentAsString();

        if (!value.isBlank()) {
            assertNotEchoed(body, value.strip());
        }
        mvc.perform(get(BRANDING).with(agency(agencyA))).andExpect(jsonPath("$.primary").value(Matchers.nullValue()));
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"{\"primary\": \"#1F5FAD\", \"secondary\": null}",
            "{\"primary\": null, \"secondary\": \"#10213A\"}", "{\"primary\": \"#1F5FAD\"}"})
    void aSingleColourIsRefused(String json) throws Exception {
        putColors(agency(agencyA), json)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value(PROBLEM + "validation-failed"))
                .andExpect(jsonPath("$.errors[?(@.field=='colorsTogether')].code").value("INVALID"));
    }

    @Test
    void twoNullColoursGoBackToTheProductTheme() throws Exception {
        putColors(agency(agencyA), BLUE_AND_NAVY).andExpect(status().isOk());

        putColors(agency(agencyA), "{\"primary\": null, \"secondary\": null}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.primary").value(Matchers.nullValue()))
                .andExpect(jsonPath("$.secondary").value(Matchers.nullValue()))
                .andExpect(jsonPath("$.primaryText").value(Matchers.nullValue()));

        mvc.perform(get(BRANDING).with(agency(agencyA)))
                .andExpect(jsonPath("$.primary").value(Matchers.nullValue()))
                .andExpect(jsonPath("$.secondary").value(Matchers.nullValue()));
    }

    // ---- droits

    @ParameterizedTest(name = "{0} lit l''identité visuelle")
    @ValueSource(strings = {"ACCOUNTANT", "SALES", "OPERATIONS"})
    void everyUserOfTheAgencyReadsTheBrandingAndTheLogo(String role) throws Exception {
        putColors(agency(agencyA), BLUE_AND_NAVY).andExpect(status().isOk());
        putLogo(agency(agencyA), LogoImages.png(300, 300, false)).andExpect(status().isOk());
        RequestPostProcessor user = agencyUser(agencyA, iam.createUser(agencyA, UserStatus.ACTIVE, role));

        mvc.perform(get(BRANDING).with(user))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.primary").value("#1F5FAD"))
                .andExpect(jsonPath("$.logoVersion").value(1));
        mvc.perform(get(LOGO).with(user))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_TYPE, "image/png"));
    }

    @ParameterizedTest(name = "{0} ne peut rien modifier")
    @ValueSource(strings = {"ACCOUNTANT", "SALES", "OPERATIONS"})
    void withoutSettingsManageEveryModificationIsForbidden(String role) throws Exception {
        putLogo(agency(agencyA), LogoImages.png(300, 300, false)).andExpect(status().isOk());
        RequestPostProcessor user = agencyUser(agencyA, iam.createUser(agencyA, UserStatus.ACTIVE, role));

        putColors(user, BLUE_AND_NAVY).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.type").value(PROBLEM + "permission-denied"))
                .andExpect(jsonPath("$.permission").value("settings.manage"));
        putLogo(user, LogoImages.png(100, 100, false)).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.permission").value("settings.manage"));
        mvc.perform(delete(LOGO).with(user)).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.permission").value("settings.manage"));

        mvc.perform(get(BRANDING).with(agency(agencyA)))
                .andExpect(jsonPath("$.primary").value(Matchers.nullValue()))
                .andExpect(jsonPath("$.logoVersion").value(1));
    }

    @Test
    void aTokenWithoutAgencyIsRefused() throws Exception {
        mvc.perform(get(BRANDING).with(agencyWithoutOrganization()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.type").value(PROBLEM + "agency-scope-required"));
    }

    // ---- logo

    @Test
    void theManagerUploadsALogoThatComesBackReducedAndWithoutMetadata() throws Exception {
        putLogo(agency(agencyA), LogoImages.pngWithText(1024, 512, "Comment", "MARQUE-TEXTE-FICTIVE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.logoVersion").value(1));

        byte[] served = getLogo(agency(agencyA), "").andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_TYPE, "image/png"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andReturn().getResponse().getContentAsByteArray();

        assertThat(LogoImages.decode(served).getWidth()).isEqualTo(512);
        assertThat(LogoImages.decode(served).getHeight()).isEqualTo(256);
        assertThat(LogoImages.chunkTypes(served)).doesNotContain("tEXt", "iTXt", "zTXt", "eXIf");
        assertThat(LogoImages.contains(served, "MARQUE-TEXTE-FICTIVE")).isFalse();
    }

    @Test
    void aJpegIsAcceptedAndServedAsAPng() throws Exception {
        putLogo(agency(agencyA), LogoImages.jpegWithMetadata(400, 300, "MARQUE-EXIF-FICTIVE"))
                .andExpect(status().isOk());

        byte[] served = getLogo(agency(agencyA), "").andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsByteArray();

        assertThat(LogoImages.startsWithPngSignature(served)).isTrue();
        assertThat(LogoImages.contains(served, "MARQUE-EXIF-FICTIVE")).isFalse();
    }

    @Test
    void withoutALogoTheLogoIsNotFound() throws Exception {
        getLogo(agency(agencyA), "").andExpect(status().isNotFound())
                .andExpect(jsonPath("$.type").value(PROBLEM + "not-found"));
    }

    @Test
    void theLogoIsNeverPublicAndItsCacheDependsOnTheVersionInTheUrl() throws Exception {
        putLogo(agency(agencyA), LogoImages.png(300, 300, false)).andExpect(status().isOk());

        getLogo(agency(agencyA), "").andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ETAG, "\"1\""))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "private"))
                .andExpect(header().string(HttpHeaders.VARY, HttpHeaders.AUTHORIZATION));
        getLogo(agency(agencyA), "?v=1").andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ETAG, "\"1\""))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "private, max-age=31536000, immutable"));
        // Une version qui n'est pas la courante n'est jamais « immutable »
        getLogo(agency(agencyA), "?v=7").andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "private"));
    }

    @ParameterizedTest(name = "If-None-Match : {0}")
    @ValueSource(strings = {"\"1\"", "W/\"1\"", "\"0\", \"1\"", "*"})
    void anUnchangedLogoAnswers304(String ifNoneMatch) throws Exception {
        putLogo(agency(agencyA), LogoImages.png(300, 300, false)).andExpect(status().isOk());

        mvc.perform(get(LOGO).with(agency(agencyA)).header(HttpHeaders.IF_NONE_MATCH, ifNoneMatch))
                .andExpect(status().isNotModified())
                .andExpect(header().string(HttpHeaders.ETAG, "\"1\""))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "private"));
    }

    @Test
    void aStaleEtagGetsTheLogo() throws Exception {
        putLogo(agency(agencyA), LogoImages.png(300, 300, false)).andExpect(status().isOk());

        mvc.perform(get(LOGO).with(agency(agencyA)).header(HttpHeaders.IF_NONE_MATCH, "\"0\""))
                .andExpect(status().isOk());
    }

    @Test
    void theStoredObjectIsEncryptedWithTheKeyOfTheAgency() throws Exception {
        putLogo(agency(agencyA), LogoImages.png(300, 300, false)).andExpect(status().isOk());
        byte[] served = getLogo(agency(agencyA), "").andReturn().getResponse().getContentAsByteArray();
        String key = ObjectKeys.brandingKey(new AgencyId(agencyA), "logo-1.png");

        byte[] raw;
        try (InputStream in = storage.get(key)) {
            raw = in.readAllBytes();
        }
        assertThat(LogoImages.startsWithPngSignature(raw)).as("l'objet stocké n'est pas un PNG en clair").isFalse();
        assertThat(LogoImages.contains(raw, "IHDR")).isFalse();
        assertThat(raw).isNotEqualTo(served);

        byte[] decrypted = TenantContext.callAsAgency(new AgencyId(agencyA), () -> readDecrypted(key));
        assertThat(decrypted).isEqualTo(served);
    }

    @Test
    void replacingTheLogoRaisesTheVersionAndDeletesTheOldObject() throws Exception {
        putLogo(agency(agencyA), LogoImages.png(300, 300, false)).andExpect(jsonPath("$.logoVersion").value(1));
        String first = ObjectKeys.brandingKey(new AgencyId(agencyA), "logo-1.png");
        assertThat(storage.exists(first)).isTrue();

        putLogo(agency(agencyA), LogoImages.png(200, 100, false)).andExpect(jsonPath("$.logoVersion").value(2));

        String second = ObjectKeys.brandingKey(new AgencyId(agencyA), "logo-2.png");
        assertThat(storage.exists(first)).as("l'ancien objet est supprimé après la validation").isFalse();
        assertThat(storage.exists(second)).isTrue();
        byte[] served = getLogo(agency(agencyA), "").andExpect(header().string(HttpHeaders.ETAG, "\"2\""))
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(LogoImages.decode(served).getWidth()).isEqualTo(200);
        assertThat(LogoImages.decode(served).getHeight()).isEqualTo(100);
    }

    @Test
    void removingTheLogoGivesA404AndDeletesTheObject() throws Exception {
        putLogo(agency(agencyA), LogoImages.png(300, 300, false)).andExpect(status().isOk());
        String key = ObjectKeys.brandingKey(new AgencyId(agencyA), "logo-1.png");

        mvc.perform(delete(LOGO).with(agency(agencyA))).andExpect(status().isNoContent());

        getLogo(agency(agencyA), "").andExpect(status().isNotFound());
        mvc.perform(get(BRANDING).with(agency(agencyA))).andExpect(jsonPath("$.logoVersion").value(Matchers.nullValue()));
        assertThat(storage.exists(key)).isFalse();

        // Idempotent : sans logo, supprimer ne change rien
        mvc.perform(delete(LOGO).with(agency(agencyA))).andExpect(status().isNoContent());
        assertThat(audit.entries(agencyA)).filteredOn(row -> row.action().equals("AGENCY_LOGO_REMOVED")).hasSize(1);

        // La version continue : 1 (dépôt), 2 (suppression), 3 (nouveau dépôt)
        putLogo(agency(agencyA), LogoImages.png(300, 300, false)).andExpect(jsonPath("$.logoVersion").value(3));
        assertThat(storage.exists(ObjectKeys.brandingKey(new AgencyId(agencyA), "logo-3.png"))).isTrue();
    }

    static Stream<Arguments> refusedLogos() {
        return Stream.of(
                Arguments.of("un SVG", LogoImages.svg(), 415, "logo-type-rejected"),
                Arguments.of("un faux PNG (texte)", LogoImages.fakePng(), 415, "logo-type-rejected"),
                Arguments.of("un GIF", LogoImages.gif(), 415, "logo-type-rejected"),
                Arguments.of("plus de 1 Mio", new byte[1024 * 1024 + 1], 413, "logo-too-large"),
                Arguments.of("une image trop petite", LogoImages.png(32, 32, false), 422, "logo-dimensions-rejected"),
                Arguments.of("une image trop grande", LogoImages.png(4097, 64, false), 422,
                        "logo-dimensions-rejected"),
                Arguments.of("un en-tête qui annonce 5000 x 5000", LogoImages.pngClaiming(5000, 5000), 422,
                        "logo-dimensions-rejected"),
                Arguments.of("une image illisible", LogoImages.pngClaiming(200, 200), 422, "logo-unreadable"),
                Arguments.of("un JPEG CMYK", LogoImages.cmykJpegWithAdobeMarker(128, 128, 0), 422,
                        "logo-unreadable"));
    }

    @ParameterizedTest(name = "{0} est refusé")
    @MethodSource("refusedLogos")
    void aRefusedLogoLeavesTheCurrentOneUntouched(String label, byte[] content, int httpStatus, String problem)
            throws Exception {
        putLogo(agency(agencyA), LogoImages.png(300, 300, false)).andExpect(jsonPath("$.logoVersion").value(1));
        byte[] before = getLogo(agency(agencyA), "").andReturn().getResponse().getContentAsByteArray();

        putLogo(agency(agencyA), content)
                .andExpect(status().is(httpStatus))
                .andExpect(jsonPath("$.type").value(PROBLEM + problem))
                // Jamais le message du décodeur ni un nom de classe
                .andExpect(jsonPath("$.detail").value(Matchers.not(Matchers.containsString("javax"))))
                .andExpect(jsonPath("$.detail").value(Matchers.not(Matchers.containsString("Exception"))));

        mvc.perform(get(BRANDING).with(agency(agencyA))).andExpect(jsonPath("$.logoVersion").value(1));
        byte[] after = getLogo(agency(agencyA), "").andReturn().getResponse().getContentAsByteArray();
        assertThat(after).isEqualTo(before);
        assertThat(storage.exists(ObjectKeys.brandingKey(new AgencyId(agencyA), "logo-2.png"))).isFalse();
    }

    @Test
    void theTooLargeResponseGivesTheLimitInBytes() throws Exception {
        putLogo(agency(agencyA), new byte[1024 * 1024 + 1]).andExpect(status().is(413))
                .andExpect(jsonPath("$.maxBytes").value(1024 * 1024));
    }

    @Test
    void theRefusalIsTranslatedIntoArabic() throws Exception {
        mvc.perform(put(LOGO).with(agency(agencyA)).contentType(MediaType.APPLICATION_OCTET_STREAM)
                        .header(HttpHeaders.ACCEPT_LANGUAGE, "ar").content(LogoImages.svg()))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.type").value(PROBLEM + "logo-type-rejected"))
                .andExpect(jsonPath("$.title").value("صيغة الشعار مرفوضة"));
    }

    @Test
    void aLogoUploadMustBeRawOctetStream() throws Exception {
        mvc.perform(put(LOGO).with(agency(agencyA)).contentType(MediaType.APPLICATION_JSON)
                        .content(LogoImages.png(100, 100, false)))
                .andExpect(status().isUnsupportedMediaType());
    }

    // ---- isolation entre agences

    @Test
    void aManagerReadsAndModifiesOnlyTheBrandingOfHisOwnAgency() throws Exception {
        putColors(agency(agencyA), BLUE_AND_NAVY).andExpect(status().isOk());
        putLogo(agency(agencyA), LogoImages.png(300, 300, false)).andExpect(status().isOk());

        mvc.perform(get(BRANDING).with(agency(agencyB)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.primary").value(Matchers.nullValue()))
                .andExpect(jsonPath("$.secondary").value(Matchers.nullValue()))
                .andExpect(jsonPath("$.logoVersion").value(Matchers.nullValue()));

        putColors(agency(agencyB), "{\"primary\": \"#8B1A1A\", \"secondary\": \"#FFF2CC\"}").andExpect(status().isOk());
        mvc.perform(delete(LOGO).with(agency(agencyB))).andExpect(status().isNoContent());

        mvc.perform(get(BRANDING).with(agency(agencyA)))
                .andExpect(jsonPath("$.primary").value("#1F5FAD"))
                .andExpect(jsonPath("$.secondary").value("#10213A"))
                .andExpect(jsonPath("$.logoVersion").value(1));
        assertThat(storage.exists(ObjectKeys.brandingKey(new AgencyId(agencyA), "logo-1.png"))).isTrue();
    }

    @Test
    void agencyBNeverReceivesTheLogoOfAgencyA() throws Exception {
        putLogo(agency(agencyA), LogoImages.png(300, 200, false)).andExpect(status().isOk());
        byte[] logoA = getLogo(agency(agencyA), "").andReturn().getResponse().getContentAsByteArray();

        getLogo(agency(agencyB), "").andExpect(status().isNotFound());
        getLogo(agency(agencyB), "?v=1").andExpect(status().isNotFound());
        mvc.perform(get(LOGO).with(agency(agencyB)).header(HttpHeaders.IF_NONE_MATCH, "\"1\""))
                .andExpect(status().isNotFound());

        putLogo(agency(agencyB), LogoImages.png(120, 90, false)).andExpect(jsonPath("$.logoVersion").value(1));
        byte[] logoB = getLogo(agency(agencyB), "").andReturn().getResponse().getContentAsByteArray();
        assertThat(logoB).isNotEqualTo(logoA);
        assertThat(LogoImages.decode(logoB).getWidth()).isEqualTo(120);
        assertThat(getLogo(agency(agencyA), "").andReturn().getResponse().getContentAsByteArray()).isEqualTo(logoA);
    }

    @Test
    void anAgencyCannotReadOrDeleteTheObjectOfAnother() throws Exception {
        putLogo(agency(agencyA), LogoImages.png(300, 300, false)).andExpect(status().isOk());
        String keyOfA = ObjectKeys.brandingKey(new AgencyId(agencyA), "logo-1.png");

        assertThatThrownBy(() -> TenantContext.callAsAgency(new AgencyId(agencyB), () -> readDecrypted(keyOfA)))
                .isInstanceOf(AgencyScopeViolationException.class);
        assertThatThrownBy(() -> TenantContext.runAsAgency(new AgencyId(agencyB), () -> encrypted.delete(keyOfA)))
                .isInstanceOf(AgencyScopeViolationException.class);
        assertThat(storage.exists(keyOfA)).isTrue();
    }

    // ---- journal d'activité

    @Test
    void theColourChangesAreAuditedWithTheOldAndNewValues() throws Exception {
        putColors(agency(agencyA), BLUE_AND_NAVY).andExpect(status().isOk());
        putColors(agency(agencyA), "{\"primary\": \"#8B1A1A\", \"secondary\": \"#FFF2CC\"}").andExpect(status().isOk());
        putColors(agency(agencyA), "{\"primary\": null, \"secondary\": null}").andExpect(status().isOk());

        List<AuditTestData.Row> rows = audit.entries(agencyA).stream()
                .filter(row -> row.action().equals("AGENCY_BRANDING_UPDATED")).toList();

        assertThat(rows).hasSize(3);
        assertThat(rows).allSatisfy(row -> {
            assertThat(row.actorType()).isEqualTo("AGENCY_USER");
            assertThat(row.entityType()).isEqualTo("AGENCY");
            assertThat(row.entityId()).isEqualTo(agencyA.toString());
        });
        assertThat((String) JsonPath.read(rows.get(0).details(), "$.oldPrimary")).isEqualTo("DEFAULT");
        assertThat((String) JsonPath.read(rows.get(0).details(), "$.newPrimary")).isEqualTo("#1F5FAD");
        assertThat((String) JsonPath.read(rows.get(0).details(), "$.newSecondary")).isEqualTo("#10213A");
        assertThat((String) JsonPath.read(rows.get(1).details(), "$.oldPrimary")).isEqualTo("#1F5FAD");
        assertThat((String) JsonPath.read(rows.get(1).details(), "$.newPrimary")).isEqualTo("#8B1A1A");
        assertThat((String) JsonPath.read(rows.get(2).details(), "$.oldSecondary")).isEqualTo("#FFF2CC");
        assertThat((String) JsonPath.read(rows.get(2).details(), "$.newPrimary")).isEqualTo("DEFAULT");
        assertThat((String) JsonPath.read(rows.get(2).details(), "$.newSecondary")).isEqualTo("DEFAULT");
    }

    @Test
    void anUnchangedColourPutIsNotAudited() throws Exception {
        putColors(agency(agencyA), BLUE_AND_NAVY).andExpect(status().isOk());
        putColors(agency(agencyA), "{\"primary\": \"#1F5FAD\", \"secondary\": \"#10213A\"}").andExpect(status().isOk());

        assertThat(audit.entries(agencyA)).filteredOn(row -> row.action().equals("AGENCY_BRANDING_UPDATED"))
                .hasSize(1);
    }

    @Test
    void theLogoActionsAreAuditedWithTheVersionAndNeverTheFileContent() throws Exception {
        putLogo(agency(agencyA), LogoImages.pngWithText(300, 300, "Title", "MARQUE-TEXTE-FICTIVE"))
                .andExpect(status().isOk());
        mvc.perform(delete(LOGO).with(agency(agencyA))).andExpect(status().isNoContent());

        List<AuditTestData.Row> rows = audit.entries(agencyA).stream()
                .filter(row -> row.action().startsWith("AGENCY_LOGO_")).toList();

        assertThat(rows).extracting(AuditTestData.Row::action)
                .containsExactlyInAnyOrder("AGENCY_LOGO_UPDATED", "AGENCY_LOGO_REMOVED");
        for (AuditTestData.Row row : rows) {
            assertThat(row.actorType()).isEqualTo("AGENCY_USER");
            assertThat(row.entityType()).isEqualTo("AGENCY");
            assertThat(row.details()).doesNotContain("MARQUE").doesNotContain("png").doesNotContain("Title");
            assertThat(JsonPath.<java.util.Map<String, Object>>read(row.details(), "$")).containsOnlyKeys("version");
        }
        assertThat(rows).filteredOn(row -> row.action().equals("AGENCY_LOGO_UPDATED"))
                .allSatisfy(row -> assertThat((Integer) JsonPath.read(row.details(), "$.version")).isEqualTo(1));
        assertThat(rows).filteredOn(row -> row.action().equals("AGENCY_LOGO_REMOVED"))
                .allSatisfy(row -> assertThat((Integer) JsonPath.read(row.details(), "$.version")).isEqualTo(2));
    }

    @Test
    void aRefusedLogoIsNotAudited() throws Exception {
        putLogo(agency(agencyA), LogoImages.svg()).andExpect(status().isUnsupportedMediaType());
        putColors(agency(agencyA), "{\"primary\": \"#FFFF00\", \"secondary\": \"#10213A\"}")
                .andExpect(status().is(422));

        assertThat(audit.entries(agencyA)).extracting(AuditTestData.Row::action)
                .noneMatch(action -> action.startsWith("AGENCY_LOGO_") || action.equals("AGENCY_BRANDING_UPDATED"));
    }

    // ---- appels

    /** Contenu déchiffré d'un objet de l'agence du périmètre courant. */
    private byte[] readDecrypted(String key) {
        try (InputStream in = encrypted.get(key)) {
            return in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private ResultActions putColors(RequestPostProcessor user, String json) throws Exception {
        return mvc.perform(put(COLORS).with(user).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private ResultActions putLogo(RequestPostProcessor user, byte[] content) throws Exception {
        return mvc.perform(put(LOGO).with(user).contentType(MediaType.APPLICATION_OCTET_STREAM).content(content));
    }

    private ResultActions getLogo(RequestPostProcessor user, String query) throws Exception {
        return mvc.perform(get(LOGO + query).with(user));
    }
}
