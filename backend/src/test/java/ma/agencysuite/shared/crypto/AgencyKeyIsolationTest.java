package ma.agencysuite.shared.crypto;

import static ma.agencysuite.shared.crypto.CryptoTestSupport.encrypt;
import static ma.agencysuite.shared.crypto.CryptoTestSupport.inAgency;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import ma.agencysuite.TestcontainersConfiguration;
import ma.agencysuite.platform.PlatformTestData;
import ma.agencysuite.shared.tenant.AgencyId;
import ma.agencysuite.shared.tenant.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Isolation de agency_encryption_key (etape 6, lot 1a, 4) : l'agence A ne lit, ne modifie, ne compte ni ne
 * supprime les cles de B. Deux barrieres : filtre Hibernate (@TenantId) et RLS de PostgreSQL, qui bloque
 * meme une requete SQL directe.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class AgencyKeyIsolationTest {

    @Autowired
    private AgencyCipher cipher;
    @Autowired
    private AgencyEncryptionKeyRepository repository;
    @Autowired
    private PlatformTestData data;
    @Autowired
    private TransactionTemplate transaction;
    @Autowired
    private EntityManager entityManager;

    private final String suffix = PlatformTestData.randomSuffix();
    private AgencyId agencyA;
    private AgencyId agencyB;

    @BeforeEach
    void createTwoAgenciesWithAKeyEach() throws Exception {
        agencyA = new AgencyId(data.createAgency("kiso-a-" + suffix));
        agencyB = new AgencyId(data.createAgency("kiso-b-" + suffix));
        encrypt(cipher, agencyA, "agencies/" + agencyA + "/x", new byte[] {1});
        encrypt(cipher, agencyB, "agencies/" + agencyB + "/x", new byte[] {1});
    }

    @AfterEach
    void deleteTestData() {
        data.deleteAgenciesWithSuffix(suffix);
    }

    @Test
    void eachAgencySeesAndCountsOnlyItsOwnKey() {
        Supplier<List<AgencyEncryptionKey>> findAll = () -> repository.findAll();
        Supplier<Long> count = () -> repository.count();
        List<AgencyEncryptionKey> seenByA = asAgency(agencyA, findAll);
        long countedByB = asAgency(agencyB, count);
        UUID idOfB = asPlatform(() -> repository.findAll().stream()
                .filter(key -> key.getAgencyId().equals(agencyB)).findFirst().orElseThrow().getId());

        assertThat(seenByA).hasSize(1);
        assertThat(seenByA.get(0).getAgencyId()).isEqualTo(agencyA);
        assertThat(countedByB).isEqualTo(1);
        // Ni par son identifiant, ni par sa version
        assertThat(asAgency(agencyA, () -> repository.findById(idOfB))).isEmpty();
        assertThat(asAgency(agencyA, () -> repository.findByKeyVersion(1)).orElseThrow().getAgencyId())
                .isEqualTo(agencyA);
    }

    @Test
    void databaseBlocksDirectSqlAcrossAgencies() {
        Number visibleToB = asAgency(agencyB, () -> (Number) entityManager
                .createNativeQuery("SELECT count(*) FROM agency_encryption_key").getSingleResult());
        int updatedByB = asAgency(agencyB, () -> entityManager
                .createNativeQuery("UPDATE agency_encryption_key SET destroyed_at = now(), wrapped_key = NULL "
                        + "WHERE agency_id = :a")
                .setParameter("a", agencyA.value()).executeUpdate());
        Number visibleWithoutScope = withoutScope(() -> (Number) entityManager
                .createNativeQuery("SELECT count(*) FROM agency_encryption_key").getSingleResult());

        assertThat(visibleToB.longValue()).isEqualTo(1);
        assertThat(updatedByB).isZero();
        assertThat(visibleWithoutScope.longValue()).isZero();
        // La cle de A est intacte
        assertThat(asAgency(agencyA, () -> repository.findByKeyVersion(1)).orElseThrow().isDestroyed()).isFalse();
    }

    @Test
    void databaseRefusesToWriteAKeyForAnotherAgency() {
        assertThatThrownBy(() -> asAgency(agencyB, () -> entityManager.createNativeQuery("""
                INSERT INTO agency_encryption_key (id, agency_id, key_version, wrapped_key, master_key_version,
                                                   created_at, updated_at, version)
                VALUES (:id, :a, 2, '\\x00', 1, now(), now(), 0)
                """).setParameter("id", UUID.randomUUID()).setParameter("a", agencyA.value()).executeUpdate()))
                .rootCause().hasMessageContaining("row-level security");
    }

    @Test
    void theApplicationRoleCanNeverDeleteAKeyRow() {
        // Meme en perimetre plateforme (RLS ouverte) et pour sa propre agence : la destruction est un
        // UPDATE, jamais un DELETE (migration V12)
        assertThatThrownBy(() -> asPlatform(() -> entityManager
                .createNativeQuery("DELETE FROM agency_encryption_key WHERE agency_id = :a")
                .setParameter("a", agencyA.value()).executeUpdate()))
                .rootCause().hasMessageContaining("permission denied");
        assertThatThrownBy(() -> asAgency(agencyA, () -> entityManager
                .createNativeQuery("DELETE FROM agency_encryption_key").executeUpdate()))
                .rootCause().hasMessageContaining("permission denied");
    }

    @Test
    void onlyOneActiveKeyPerAgencyIsAllowedByTheDatabase() {
        assertThatThrownBy(() -> asAgency(agencyA, () -> entityManager.createNativeQuery("""
                INSERT INTO agency_encryption_key (id, agency_id, key_version, wrapped_key, master_key_version,
                                                   created_at, updated_at, version)
                VALUES (:id, :a, 2, '\\x00', 1, now(), now(), 0)
                """).setParameter("id", UUID.randomUUID()).setParameter("a", agencyA.value()).executeUpdate()))
                .rootCause().hasMessageContaining("uk_agency_encryption_key_active");
    }

    @Test
    void aDestroyedKeyMustNotKeepItsWrappedKey() {
        assertThatThrownBy(() -> asAgency(agencyA, () -> entityManager.createNativeQuery(
                "UPDATE agency_encryption_key SET destroyed_at = now() WHERE agency_id = :a")
                .setParameter("a", agencyA.value()).executeUpdate()))
                .rootCause().hasMessageContaining("ck_agency_encryption_key_wrapped");
    }

    @Test
    void agencyAScopeCannotUseTheCipherForAgencyB() {
        assertThatThrownBy(() -> inAgency(agencyA, () -> cipher.encryptingStream(agencyB, "agencies/" + agencyB + "/x",
                new java.io.ByteArrayOutputStream()))).isInstanceOf(AgencyScopeViolationException.class);
    }

    private <T> T asAgency(AgencyId agency, Supplier<T> work) {
        return TenantContext.callAsAgency(agency, () -> transaction.execute(status -> work.get()));
    }

    private <T> T asPlatform(Supplier<T> work) {
        return TenantContext.callAsPlatform(() -> transaction.execute(status -> work.get()));
    }

    private <T> T withoutScope(Supplier<T> work) {
        return transaction.execute(status -> work.get());
    }
}
