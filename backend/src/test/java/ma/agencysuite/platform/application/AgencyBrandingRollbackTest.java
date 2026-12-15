package ma.agencysuite.platform.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.UUID;
import ma.agencysuite.iam.application.AuditTrail;
import ma.agencysuite.iam.domain.AuditAction;
import ma.agencysuite.platform.BrandingTest;
import ma.agencysuite.platform.LogoImages;
import ma.agencysuite.platform.PlatformTestData;
import ma.agencysuite.shared.storage.ObjectKeys;
import ma.agencysuite.shared.storage.ObjectStorage;
import ma.agencysuite.shared.tenant.AgencyId;
import ma.agencysuite.shared.tenant.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Une transaction annulée ne laisse aucun objet orphelin et ne perd pas le logo courant (US-108) : l'objet est écrit dans la
 * transaction, donc supprimé si elle est annulée ; l'ancien n'est supprimé qu'après la validation. L'échec est simulé
 * par l'écriture du journal d'activité, qui fait partie de la même transaction.
 */
@BrandingTest
class AgencyBrandingRollbackTest {

    @Autowired
    private AgencyBranding branding;
    @Autowired
    private PlatformTestData data;
    @Autowired
    private ObjectStorage storage;
    @Autowired
    private TransactionTemplate transaction;
    @MockitoSpyBean
    private AuditTrail auditTrail;

    private final String suffix = PlatformTestData.randomSuffix();
    private UUID agencyId;
    private AgencyId agency;

    @BeforeEach
    void createAgency() {
        agencyId = data.createAgency("rollback-brand-" + suffix);
        agency = new AgencyId(agencyId);
    }

    @AfterEach
    void cleanUp() {
        Mockito.reset(auditTrail);
        data.deleteAgenciesWithSuffix(suffix);
    }

    @Test
    void aFailedFirstUploadLeavesNoObjectAndNoLogo() {
        failTheAuditOf(AuditAction.AGENCY_LOGO_UPDATED);

        assertThatThrownBy(() -> upload(LogoImages.png(300, 300, false))).isInstanceOf(IllegalStateException.class);

        assertThat(storage.exists(ObjectKeys.brandingKey(agency, "logo-1.png"))).isFalse();
        assertThat(TenantContext.callAsAgency(agency, () -> branding.view(agencyId)).logoVersion()).isNull();
    }

    @Test
    void aFailedReplacementKeepsTheCurrentLogoAndRemovesTheNewObject() {
        upload(LogoImages.png(300, 300, false));
        byte[] before = TenantContext.callAsAgency(agency, branding::logo).png();
        failTheAuditOf(AuditAction.AGENCY_LOGO_UPDATED);

        assertThatThrownBy(() -> upload(LogoImages.png(100, 100, false))).isInstanceOf(IllegalStateException.class);

        assertThat(storage.exists(ObjectKeys.brandingKey(agency, "logo-1.png"))).as("le logo courant reste").isTrue();
        assertThat(storage.exists(ObjectKeys.brandingKey(agency, "logo-2.png"))).as("aucun orphelin").isFalse();
        AgencyBranding.Logo after = TenantContext.callAsAgency(agency, branding::logo);
        assertThat(after.version()).isEqualTo(1);
        assertThat(after.png()).isEqualTo(before);
    }

    @Test
    void aFailedRemovalKeepsTheLogoAndItsObject() {
        upload(LogoImages.png(300, 300, false));
        failTheAuditOf(AuditAction.AGENCY_LOGO_REMOVED);

        assertThatThrownBy(() -> TenantContext.runAsAgency(agency, branding::removeLogo))
                .isInstanceOf(IllegalStateException.class);

        assertThat(storage.exists(ObjectKeys.brandingKey(agency, "logo-1.png"))).isTrue();
        assertThat(TenantContext.callAsAgency(agency, () -> branding.view(agencyId)).logoVersion()).isEqualTo(1);
    }

    /**
     * {@code AuditTrail.record} est {@code @Transactional(MANDATORY)} : l'appel du stub passe par le proxy
     * transactionnel, donc il se déclare dans une transaction.
     */
    private void failTheAuditOf(AuditAction action) {
        transaction.executeWithoutResult(status -> doThrow(
                new IllegalStateException("échec simulé de l'écriture du journal")).when(auditTrail)
                .record(any(), eq(action), any(), any(), any()));
    }

    private AgencyBranding.View upload(byte[] png) {
        return TenantContext.callAsAgency(agency, () -> {
            try {
                return branding.uploadLogo(png.length, new ByteArrayInputStream(png));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
    }
}
