package ma.agencysuite.shared.tasks;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import jakarta.persistence.EntityManager;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import ma.agencysuite.TestcontainersConfiguration;
import ma.agencysuite.platform.PlatformTestData;
import ma.agencysuite.shared.tenant.AgencyId;
import ma.agencysuite.shared.tenant.TenantContext;
import org.assertj.core.api.AbstractThrowableAssert;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.hibernate.query.NativeQuery;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Bornes des paramètres des deux fonctions SQL qui traversent les agences (V13) : un appelant qui détournerait le
 * rôle applicatif ne peut ni tout prendre d'un coup, ni poser un bail de plusieurs années, ni jouer avec l'horloge, ni
 * purger ce qui date d'hier. Chaque borne refusée a son test ; les bornes elles-mêmes sont acceptées. Un appel refusé
 * lève l'erreur 22023 AVANT toute écriture (la tâche reste intacte).
 *
 * <p>Les instants sont pris par rapport à l'horloge de la base ({@link DatabaseClock}), avec au moins une minute de
 * marge : seule la comparaison entre les deux paramètres (le bail) est testée à la milliseconde.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class TaskFunctionBoundsTest {

    private static final String CLAIM = """
            SELECT task_id FROM claim_background_tasks(CAST(:now AS timestamptz), CAST(:until AS timestamptz),
                                                       CAST(:worker AS varchar), CAST(:limit AS integer))
            """;
    private static final String PURGE = "SELECT purge_background_tasks(CAST(:before AS timestamptz))";
    private static final String INVALID_PARAMETER = "22023";

    @Autowired
    private TaskQueue queue;
    @Autowired
    private PlatformTestData data;
    @Autowired
    private TransactionTemplate transaction;
    @Autowired
    private EntityManager entityManager;

    private final String suffix = PlatformTestData.randomSuffix();
    private AgencyId agency;
    private UUID task;
    private Instant dbNow;

    @BeforeEach
    void createAgencyWithATaskAndReadTheDatabaseClock() {
        agency = new AgencyId(data.createAgency("tfb-" + suffix));
        task = TenantContext.callAsAgency(agency, () -> transaction.execute(
                status -> queue.enqueue("BOUNDS", Map.of("n", 1))));
        dbNow = DatabaseClock.now(transaction, entityManager);
    }

    @AfterEach
    void deleteTestData() {
        data.deleteAgenciesWithSuffix(suffix);
    }

    // ---- claim : limite (p_limit de 1 a 100)

    @ParameterizedTest
    @ValueSource(ints = {1, 100})
    void claimAcceptsTheLimitBounds(int limit) {
        assertThatCode(() -> claim(dbNow, dbNow.plusSeconds(60), "worker-bounds", limit)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 101, 1000})
    void claimRefusesALimitOutsideOneToHundred(int limit) {
        assertRefused(() -> claim(dbNow, dbNow.plusSeconds(60), "worker-bounds", limit), "p_limit must be between 1 and 100");
    }

    // ---- claim : bail (p_lease_until - p_now de 1 seconde a 1 heure)

    @ParameterizedTest
    @ValueSource(longs = {1_000, 60_000, 3_600_000})
    void claimAcceptsTheLeaseBounds(long leaseMillis) {
        assertThatCode(() -> claim(dbNow, dbNow.plusMillis(leaseMillis), "worker-bounds", 5)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(longs = {0, 999, -1_000, -3_600_000})
    void claimRefusesALeaseShorterThanOneSecond(long leaseMillis) {
        assertRefused(() -> claim(dbNow, dbNow.plusMillis(leaseMillis), "worker-bounds", 5),
                "must be between 1 second and 1 hour");
    }

    @ParameterizedTest
    @ValueSource(longs = {3_600_001, 7_200_000, 86_400_000, 31_536_000_000L})
    void claimRefusesALeaseLongerThanOneHour(long leaseMillis) {
        assertRefused(() -> claim(dbNow, dbNow.plusMillis(leaseMillis), "worker-bounds", 5),
                "must be between 1 second and 1 hour");
    }

    // ---- claim : horloge (p_now a moins de 5 minutes de l'horloge de la base)

    @ParameterizedTest
    @ValueSource(longs = {-240, 0, 240})
    void claimAcceptsAClockWithinFiveMinutesOfTheDatabase(long offsetSeconds) {
        Instant now = dbNow.plusSeconds(offsetSeconds);

        assertThatCode(() -> claim(now, now.plusSeconds(60), "worker-bounds", 5)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(longs = {-360, -3_600, -86_400, 360, 3_600, 86_400, 31_536_000})
    void claimRefusesAClockMoreThanFiveMinutesAwayFromTheDatabase(long offsetSeconds) {
        Instant now = dbNow.plusSeconds(offsetSeconds);

        assertRefused(() -> claim(now, now.plusSeconds(60), "worker-bounds", 5),
                "p_now must be within 5 minutes of the database clock");
    }

    // ---- claim : parametres obligatoires

    @Test
    void claimRefusesAMissingParameter() {
        Instant until = dbNow.plusSeconds(60);

        assertRefused(() -> claim(null, until, "worker-bounds", 5), "are required");
        assertRefused(() -> claim(dbNow, null, "worker-bounds", 5), "are required");
        assertRefused(() -> claim(dbNow, until, null, 5), "are required");
        assertRefused(() -> claim(dbNow, until, "", 5), "are required");
        assertRefused(() -> claim(dbNow, until, "worker-bounds", null), "are required");
    }

    /** Une borne refusee ne laisse aucune trace : la tache reste telle qu'elle a ete enregistree. */
    @Test
    void aRefusedClaimTouchesNothing() {
        assertThatThrownBy(() -> claim(dbNow.plusSeconds(3_600), dbNow.plusSeconds(3_660), "worker-bounds", 100));
        assertThatThrownBy(() -> claim(dbNow, dbNow.plusSeconds(7_200), "worker-bounds", 100));
        assertThatThrownBy(() -> claim(dbNow, dbNow.plusSeconds(60), "worker-bounds", 101));

        Object[] row = taskRow();
        assertThat(row[0]).isEqualTo("PENDING");
        assertThat(row[1]).isEqualTo(0);
        assertThat(row[2]).isNull();
        assertThat(row[3]).isNull();
    }

    // ---- purge (p_before au plus tard now() - 1 jour)

    @ParameterizedTest
    @ValueSource(longs = {-86_460, -172_800, -604_800})
    void purgeAcceptsAThresholdAtLeastOneDayOld(long offsetSeconds) {
        Instant before = dbNow.plusSeconds(offsetSeconds);

        assertThatCode(() -> purge(before)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(longs = {-86_340, -3_600, 0, 3_600, 86_400, 31_536_000})
    void purgeRefusesAThresholdMoreRecentThanOneDay(long offsetSeconds) {
        Instant before = dbNow.plusSeconds(offsetSeconds);

        assertRefused(() -> purge(before), "must not be later than now() minus 1 day");
    }

    @Test
    void purgeRefusesAMissingThreshold() {
        assertRefused(() -> purge(null), "p_before is required");
    }

    /** Seuil accepte : seules les taches DONE plus anciennes sont supprimees ; seuil refuse : rien ne l'est. */
    @Test
    void aRefusedPurgeDeletesNothingAndAnAcceptedOneOnlyDeletesOldDoneTasks() {
        finish(task, dbNow.minus(Duration.ofDays(10)));

        assertThatThrownBy(() -> purge(dbNow.minusSeconds(3_600)));
        assertThat(taskExists()).isTrue();

        purge(dbNow.minus(Duration.ofDays(2)));
        assertThat(taskExists()).isFalse();
    }

    // ---- aides

    private static void assertRefused(ThrowingCallable call, String message) {
        AbstractThrowableAssert<?, ? extends Throwable> assertion = assertThatThrownBy(call).rootCause();
        assertion.hasMessageContaining(message);
        assertion.isInstanceOfSatisfying(SQLException.class,
                error -> assertThat(error.getSQLState()).as("SQLSTATE").isEqualTo(INVALID_PARAMETER));
    }

    private List<?> claim(Instant now, Instant leaseUntil, String worker, Integer limit) {
        return transaction.execute(status -> {
            NativeQuery<?> query = entityManager.createNativeQuery(CLAIM).unwrap(NativeQuery.class);
            query.setParameter("now", now, Instant.class);
            query.setParameter("until", leaseUntil, Instant.class);
            query.setParameter("worker", worker, String.class);
            query.setParameter("limit", limit, Integer.class);
            return query.getResultList();
        });
    }

    private void purge(Instant before) {
        transaction.executeWithoutResult(status -> {
            NativeQuery<?> query = entityManager.createNativeQuery(PURGE).unwrap(NativeQuery.class);
            query.setParameter("before", before, Instant.class);
            query.getSingleResult();
        });
    }

    private void finish(UUID id, Instant finishedAt) {
        platform(() -> entityManager.createNativeQuery("""
                UPDATE background_task SET status = 'DONE', finished_at = :t WHERE id = :id
                """).setParameter("t", finishedAt).setParameter("id", id).executeUpdate());
    }

    private Object[] taskRow() {
        return platform(() -> {
            @SuppressWarnings("unchecked")
            List<Object[]> rows = entityManager.createNativeQuery(
                    "SELECT status, attempts, locked_by, locked_until FROM background_task WHERE id = :id")
                    .setParameter("id", task).getResultList();
            return rows.get(0);
        });
    }

    private boolean taskExists() {
        Number count = platform(() -> (Number) entityManager.createNativeQuery(
                "SELECT count(*) FROM background_task WHERE id = :id").setParameter("id", task).getSingleResult());
        return count.intValue() == 1;
    }

    private <T> T platform(Supplier<T> work) {
        return TenantContext.callAsPlatform(() -> transaction.execute(status -> work.get()));
    }
}
