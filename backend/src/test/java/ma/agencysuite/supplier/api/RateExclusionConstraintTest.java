package ma.agencysuite.supplier.api;

import static ma.agencysuite.TestTokens.agency;
import static ma.agencysuite.supplier.SupplierApi.rate;
import static ma.agencysuite.supplier.SupplierApi.room;
import static ma.agencysuite.supplier.SupplierApi.supplier;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.catchThrowable;

import jakarta.persistence.EntityManager;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.UUID;
import java.util.function.Supplier;
import ma.agencysuite.TestcontainersConfiguration;
import ma.agencysuite.platform.PlatformTestData;
import ma.agencysuite.shared.id.Uuids;
import ma.agencysuite.shared.money.Money;
import ma.agencysuite.shared.tenant.AgencyId;
import ma.agencysuite.shared.tenant.TenantContext;
import ma.agencysuite.supplier.SupplierApi;
import ma.agencysuite.supplier.domain.Rate;
import ma.agencysuite.supplier.domain.RateBasis;
import ma.agencysuite.supplier.domain.RateData;
import ma.agencysuite.supplier.infrastructure.RateRepository;
import ma.agencysuite.supplier.infrastructure.SupplierConstraints;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Seconde barriere du non-chevauchement des tarifs (migration V11) : la contrainte d'exclusion
 * {@code ex_rate_no_overlap} de la base refuse une insertion directe en SQL qui chevauche un tarif
 * non archive de la meme prestation et de la meme base, sans passer par le controle applicatif, et
 * n'accepte que ce que la regle applicative accepte.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class RateExclusionConstraintTest {

    private static final String EXCLUSION_VIOLATION = "23P01";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private PlatformTestData data;
    @Autowired
    private TransactionTemplate transaction;
    @Autowired
    private EntityManager entityManager;
    @Autowired
    private RateRepository rates;

    private final String suffix = PlatformTestData.randomSuffix();
    private SupplierApi api;
    private UUID agencyId;
    private UUID room;
    private UUID suite;

    @BeforeEach
    void createCatalog() throws Exception {
        api = new SupplierApi(mvc);
        agencyId = data.createAgency("excl-" + suffix);
        UUID riad = api.createSupplierOk(agency(agencyId), supplier("RIAD", "Riad Atlas Test"));
        room = api.createProductOk(agency(agencyId), riad, room("Chambre double"));
        suite = api.createProductOk(agency(agencyId), riad, room("Suite"));
        // Janvier a juin 2027, base DOUBLE : le tarif que les insertions directes vont chevaucher.
        api.createRateOk(agency(agencyId), room, rate("DOUBLE", "2027-01-01", "2027-06-30", "95", null));
    }

    @AfterEach
    void cleanUp() {
        data.deleteAgenciesWithSuffix(suffix);
    }

    @Test
    void theDatabaseRefusesAnOverlappingRateInsertedDirectlyInSql() {
        for (String[] period : new String[][] {
                {"2027-06-15", "2027-07-15"},   // chevauchement partiel
                {"2027-03-01", "2027-03-31"},   // a l'interieur
                {"2026-12-01", "2027-07-31"},   // autour
                {"2027-06-30", "2027-12-31"},   // meme jour de fin = chevauchement (dates incluses)
                {"2026-07-01", "2027-01-01"}}) { // meme jour de debut
            Throwable error = catchThrowable(() -> insert(room, "DOUBLE", period[0], period[1], false));

            assertThat(error).as(period[0] + " -> " + period[1]).isNotNull();
            SQLException cause = (SQLException) NestedExceptionUtils.getMostSpecificCause(error);
            assertThat(cause.getSQLState()).isEqualTo(EXCLUSION_VIOLATION);
            assertThat(cause.getMessage()).contains(SupplierConstraints.RATE_NO_OVERLAP);
        }
    }

    @Test
    void theDatabaseAcceptsWhatTheApplicationRuleAccepts() {
        // Le lendemain du dernier jour, et la veille du premier : aucun jour commun.
        assertThatCode(() -> insert(room, "DOUBLE", "2027-07-01", "2027-12-31", false)).doesNotThrowAnyException();
        assertThatCode(() -> insert(room, "DOUBLE", "2026-07-01", "2026-12-31", false)).doesNotThrowAnyException();
        // Une autre base, une autre prestation.
        assertThatCode(() -> insert(room, "SINGLE", "2027-01-01", "2027-06-30", false)).doesNotThrowAnyException();
        assertThatCode(() -> insert(suite, "DOUBLE", "2027-01-01", "2027-06-30", false)).doesNotThrowAnyException();
        // Un tarif archive est ignore, meme s'il chevauche.
        assertThatCode(() -> insert(room, "DOUBLE", "2027-03-01", "2027-03-31", true)).doesNotThrowAnyException();
    }

    @Test
    void theDatabaseAlsoChecksTheRestorationOfAnArchivedRate() {
        UUID archived = insert(room, "DOUBLE", "2027-03-01", "2027-03-31", true);

        Throwable error = catchThrowable(() -> inAgency(() -> transaction.execute(status -> entityManager
                .createNativeQuery("UPDATE rate SET archived_at = NULL WHERE id = :id")
                .setParameter("id", archived).executeUpdate())));

        assertThat(error).isNotNull();
        assertThat(((SQLException) NestedExceptionUtils.getMostSpecificCause(error)).getSQLState())
                .isEqualTo(EXCLUSION_VIOLATION);
    }

    @Test
    void theViolationIsRecognisedByItsNameThroughTheRepositoryButNotAnotherOne() {
        RateData overlapping = new RateData(RateBasis.DOUBLE, LocalDate.parse("2027-06-15"),
                LocalDate.parse("2027-07-15"), Money.exact("100", "EUR"), null);

        DataIntegrityViolationException overlap = (DataIntegrityViolationException) catchThrowable(
                () -> inAgency(() -> transaction.execute(status -> rates.saveAndFlush(Rate.create(room, overlapping)))));
        assertThat(overlap).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(SupplierConstraints.isRateOverlap(overlap)).isTrue();

        // Une autre contrainte (cle composee vers une prestation inconnue) n'est pas reconnue.
        DataIntegrityViolationException other = (DataIntegrityViolationException) catchThrowable(
                () -> inAgency(() -> transaction.execute(status -> rates.saveAndFlush(
                        Rate.create(UUID.randomUUID(), overlapping)))));
        assertThat(other).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(SupplierConstraints.isRateOverlap(other)).isFalse();
    }

    /** Insertion SQL directe, sans passer par RateBook : dans le perimetre de l'agence, comme l'application. */
    private UUID insert(UUID productId, String basis, String from, String to, boolean archived) {
        UUID id = Uuids.v7();
        String archivedAt = archived ? "now()" : "NULL";
        inAgency(() -> transaction.execute(status -> entityManager.createNativeQuery("""
                INSERT INTO rate (id, agency_id, product_id, basis, valid_from, valid_to, purchase_amount,
                                  purchase_currency, archived_at, created_at, updated_at, version)
                VALUES (:id, :agency, :product, :basis, :from, :to, 100, 'EUR', %s, now(), now(), 0)
                """.formatted(archivedAt))
                .setParameter("id", id)
                .setParameter("agency", agencyId)
                .setParameter("product", productId)
                .setParameter("basis", basis)
                .setParameter("from", LocalDate.parse(from))
                .setParameter("to", LocalDate.parse(to))
                .executeUpdate()));
        return id;
    }

    private <T> T inAgency(Supplier<T> work) {
        return TenantContext.callAsAgency(new AgencyId(agencyId), work::get);
    }
}
