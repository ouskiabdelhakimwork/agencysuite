package ma.agencysuite.platform.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import ma.agencysuite.platform.BrandingTest;
import ma.agencysuite.platform.LogoImages;
import ma.agencysuite.platform.PlatformTestData;
import ma.agencysuite.platform.application.BrandingException.ColorTooLight;
import ma.agencysuite.shared.storage.ObjectKeys;
import ma.agencysuite.shared.storage.ObjectStorage;
import ma.agencysuite.shared.tenant.AgencyId;
import ma.agencysuite.shared.tenant.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Le service d'identité visuelle n'ouvre jamais de périmètre (US-108) : une agence ne voit et ne modifie que la sienne,
 * l'éditeur (périmètre plateforme) lit et modifie les couleurs de toute agence mais n'a aucun accès au logo, et sans
 * périmètre rien n'est visible. Deux dépôts simultanés se suivent (ligne verrouillée).
 */
@BrandingTest
class AgencyBrandingTest {

    private static final String BLUE = "#1F5FAD";
    private static final String NAVY = "#10213A";

    @Autowired
    private AgencyBranding branding;
    @Autowired
    private PlatformTestData data;
    @Autowired
    private ObjectStorage storage;

    private final String suffix = PlatformTestData.randomSuffix();
    private UUID agencyA;
    private UUID agencyB;

    @BeforeEach
    void createTwoAgencies() {
        agencyA = data.createAgency("svc-brand-a-" + suffix);
        agencyB = data.createAgency("svc-brand-b-" + suffix);
    }

    @AfterEach
    void deleteTestAgencies() {
        data.deleteAgenciesWithSuffix(suffix);
    }

    // ---- périmètre agence

    @Test
    void anAgencyScopeSeesAndChangesOnlyItsOwnAgency() {
        TenantContext.runAsAgency(new AgencyId(agencyA), () -> branding.updateColors(agencyA, BLUE, NAVY));

        TenantContext.runAsAgency(new AgencyId(agencyB), () -> {
            assertThatThrownBy(() -> branding.view(agencyA)).isInstanceOf(AgencyNotFoundException.class);
            assertThatThrownBy(() -> branding.updateColors(agencyA, "#8B1A1A", "#FFF2CC"))
                    .isInstanceOf(AgencyNotFoundException.class);
            assertThat(branding.view(agencyB).primary()).isNull();
        });
        TenantContext.runAsAgency(new AgencyId(agencyA), () -> assertThat(branding.view(agencyA).primary())
                .isEqualTo(BLUE));
    }

    @Test
    void anAgencyScopeCannotUseTheBackofficeCalls() {
        TenantContext.runAsAgency(new AgencyId(agencyA), () -> {
            assertThatThrownBy(() -> branding.viewForBackoffice(agencyA)).isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> branding.updateColorsForBackoffice(agencyA, BLUE, NAVY))
                    .isInstanceOf(IllegalStateException.class);
        });
        TenantContext.runAsAgency(new AgencyId(agencyA), () -> assertThat(branding.view(agencyA).primary()).isNull());
    }

    // ---- périmètre plateforme

    @Test
    void thePlatformScopeReadsAndChangesTheColoursOfAnyAgency() {
        TenantContext.runAsPlatform(() -> {
            branding.updateColorsForBackoffice(agencyA, BLUE, NAVY);
            assertThat(branding.viewForBackoffice(agencyA).primary()).isEqualTo(BLUE);
            assertThat(branding.viewForBackoffice(agencyB).primary()).isNull();
            assertThatThrownBy(() -> branding.viewForBackoffice(UUID.randomUUID()))
                    .isInstanceOf(AgencyNotFoundException.class);
        });
    }

    @Test
    void thePlatformScopeHasNoAccessToTheLogo() {
        byte[] png = LogoImages.png(300, 300, false);

        TenantContext.runAsPlatform(() -> {
            assertThatThrownBy(branding::logo).isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(branding::removeLogo).isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> branding.uploadLogo(png.length, new ByteArrayInputStream(png)))
                    .isInstanceOf(IllegalStateException.class);
        });
        assertThat(storage.exists(ObjectKeys.brandingKey(new AgencyId(agencyA), "logo-1.png"))).isFalse();
    }

    // ---- sans périmètre

    @Test
    void withoutAScopeNothingIsVisibleOrChangeable() {
        assertThatThrownBy(() -> branding.view(agencyA)).isInstanceOf(AgencyNotFoundException.class);
        assertThatThrownBy(() -> branding.updateColors(agencyA, BLUE, NAVY))
                .isInstanceOf(AgencyNotFoundException.class);
        assertThatThrownBy(branding::logo).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(branding::removeLogo).isInstanceOf(IllegalStateException.class);
        TenantContext.runAsPlatform(() -> assertThat(branding.viewForBackoffice(agencyA).primary()).isNull());
    }

    // ---- règles

    @Test
    void theServiceRefusesALoneColourAndAMalformedOneAsProgrammingErrors() {
        TenantContext.runAsAgency(new AgencyId(agencyA), () -> {
            assertThatThrownBy(() -> branding.updateColors(agencyA, BLUE, null))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> branding.updateColors(agencyA, null, NAVY))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> branding.updateColors(agencyA, "rouge", NAVY))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThat(branding.view(agencyA).primary()).isNull();
        });
    }

    @Test
    void theServiceRefusesAPrimaryColourTooLightAndKeepsTheCurrentOnes() {
        TenantContext.runAsAgency(new AgencyId(agencyA), () -> {
            branding.updateColors(agencyA, BLUE, NAVY);

            assertThatThrownBy(() -> branding.updateColors(agencyA, "#FFFFFF", NAVY)).isInstanceOf(ColorTooLight.class);
            assertThat(branding.view(agencyA).primary()).isEqualTo(BLUE);
        });
    }

    // ---- concurrence

    /**
     * Deux gérants déposent un logo au même instant : la ligne de l'agence est verrouillée, les dépôts se suivent (versions
     * 1 puis 2), le premier objet est supprimé par le second, et il ne reste que le logo courant.
     */
    @Test
    void twoSimultaneousUploadsFollowEachOtherAndLeaveOnlyTheCurrentObject() throws Exception {
        byte[] first = LogoImages.png(300, 200, false);
        byte[] second = LogoImages.png(150, 100, false);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<Integer> a = executor.submit(upload(first, start));
            Future<Integer> b = executor.submit(upload(second, start));
            start.countDown();

            List<Integer> versions = List.of(a.get(60, TimeUnit.SECONDS), b.get(60, TimeUnit.SECONDS));

            assertThat(versions).containsExactlyInAnyOrder(1, 2);
        } finally {
            executor.shutdownNow();
        }
        AgencyBranding.Logo current = TenantContext.callAsAgency(new AgencyId(agencyA), branding::logo);
        assertThat(current.version()).isEqualTo(2);
        assertThat(storage.exists(ObjectKeys.brandingKey(new AgencyId(agencyA), "logo-1.png"))).isFalse();
        assertThat(storage.exists(ObjectKeys.brandingKey(new AgencyId(agencyA), "logo-2.png"))).isTrue();
    }

    private Callable<Integer> upload(byte[] png, CountDownLatch start) {
        return () -> {
            start.await();
            return TenantContext.callAsAgency(new AgencyId(agencyA), () -> {
                try {
                    return branding.uploadLogo(png.length, new ByteArrayInputStream(png)).logoVersion();
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            });
        };
    }
}
