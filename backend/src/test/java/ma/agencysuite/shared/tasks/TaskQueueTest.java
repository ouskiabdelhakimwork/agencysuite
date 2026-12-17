package ma.agencysuite.shared.tasks;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import jakarta.persistence.EntityManager;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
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
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Enregistrement d'une tâche (étape 6, lot 1b, 1.2) : dans la transaction de l'appelant, agence prise dans le
 * périmètre, charge utile contrôlée. PostgreSQL réel.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class TaskQueueTest {

    @Autowired
    private TaskQueue queue;
    @Autowired
    private PlatformTestData data;
    @Autowired
    private TaskRunnerAccess runner;
    @Autowired
    private TransactionTemplate transaction;
    @Autowired
    private EntityManager entityManager;

    private final String suffix = PlatformTestData.randomSuffix();
    private AgencyId agencyA;
    private AgencyId agencyB;

    @BeforeEach
    void createTwoAgencies() {
        agencyA = new AgencyId(data.createAgency("tq-a-" + suffix));
        agencyB = new AgencyId(data.createAgency("tq-b-" + suffix));
    }

    @AfterEach
    void deleteTestData() {
        data.deleteAgenciesWithSuffix(suffix);
    }

    @Test
    void aTaskEnqueuedInACommittedTransactionExistsAndIsReady() {
        UUID fileId = UUID.randomUUID();
        Instant before = Instant.now();

        UUID taskId = inAgency(agencyA, () -> transaction.execute(status -> queue.enqueue("FILE_SCAN",
                Map.of("fileId", fileId.toString()))));

        List<Object[]> rows = rows(agencyA);
        assertThat(rows).hasSize(1);
        Object[] row = rows.get(0);
        assertThat(row[0]).isEqualTo(taskId);
        assertThat(row[1]).isEqualTo(agencyA.value());                        // agence du perimetre
        assertThat(row[2]).isEqualTo("FILE_SCAN");
        assertThat((String) row[3]).contains(fileId.toString());
        assertThat(row[4]).isEqualTo("PENDING");
        assertThat(row[5]).isEqualTo(0);                                       // attempts
        assertThat(row[6]).isEqualTo(5);                                       // max_attempts par defaut
        assertThat(toInstant(row[7])).isBetween(before.minusSeconds(1), Instant.now().plusSeconds(1));
        assertThat(row[8]).as("locked_until").isNull();
        assertThat(row[9]).as("locked_by").isNull();
        assertThat(row[10]).as("last_error_code").isNull();
        assertThat(row[11]).as("finished_at").isNull();
    }

    @Test
    void aTaskCanHaveItsOwnMaximumNumberOfAttempts() {
        UUID fileId = UUID.randomUUID();

        inAgency(agencyA, () -> transaction.execute(status -> queue.enqueue("FILE_SCAN",
                Map.of("fileId", fileId.toString()), 10)));
        inAgency(agencyA, () -> transaction.execute(status -> queue.enqueue("OTHER_TYPE", Map.of("n", 1), 1)));
        inAgency(agencyA, () -> transaction.execute(status -> queue.enqueue("OTHER_TYPE", Map.of("n", 2), 100)));

        assertThat(rows(agencyA)).extracting(row -> row[6]).containsExactlyInAnyOrder(10, 1, 100);
    }

    @Test
    void aNumberOfAttemptsOutsideOneToOneHundredIsRefusedBeforeAnythingIsWritten() {
        for (int attempts : new int[] {0, -1, 101}) {
            assertThatThrownBy(() -> inAgency(agencyA, () -> transaction.execute(status -> queue.enqueue("FILE_SCAN",
                    Map.of("n", 1), attempts)))).isInstanceOf(IllegalArgumentException.class);
        }

        assertThat(rows(agencyA)).isEmpty();
    }

    @Test
    void theDefaultNumberOfAttemptsStillComesFromTheGeneralSetting() {
        inAgency(agencyA, () -> transaction.execute(status -> queue.enqueue("OTHER_TYPE", Map.of("n", 1))));

        assertThat(rows(agencyA)).extracting(row -> row[6]).containsExactly(5);
    }

    @Test
    void aTransactionThatIsRolledBackLeavesNoTask() {
        inAgency(agencyA, () -> transaction.execute(status -> {
            queue.enqueue("FILE_SCAN", Map.of("fileId", UUID.randomUUID().toString()));
            status.setRollbackOnly();
            return null;
        }));

        assertThat(rows(agencyA)).isEmpty();
    }

    @Test
    void aFailureAfterEnqueuingCancelsTheTaskWithTheData() {
        assertThatThrownBy(() -> inAgency(agencyA, () -> transaction.execute(status -> {
            queue.enqueue("FILE_SCAN", Map.of("fileId", UUID.randomUUID().toString()));
            throw new IllegalStateException("la donnee n'a pas pu etre enregistree");
        }))).isInstanceOf(IllegalStateException.class);

        assertThat(rows(agencyA)).isEmpty();
    }

    @Test
    void enqueuingWithoutATransactionIsRefused() {
        assertThatThrownBy(() -> inAgency(agencyA, () -> queue.enqueue("FILE_SCAN",
                Map.of("fileId", UUID.randomUUID().toString()))))
                .isInstanceOf(IllegalTransactionStateException.class);

        assertThat(rows(agencyA)).isEmpty();
    }

    @Test
    void theAgencyIsAlwaysTheOneOfTheCurrentScope() {
        inAgency(agencyA, () -> transaction.execute(status -> queue.enqueue("FILE_SCAN", Map.of("n", 1))));
        inAgency(agencyB, () -> transaction.execute(status -> queue.enqueue("FILE_SCAN", Map.of("n", 2))));

        assertThat(rows(agencyA)).hasSize(1);
        assertThat(rows(agencyA).get(0)[1]).isEqualTo(agencyA.value());
        assertThat(rows(agencyB)).hasSize(1);
        assertThat(rows(agencyB).get(0)[1]).isEqualTo(agencyB.value());
    }

    @Test
    void outsideAnAgencyScopeEnqueuingIsRefusedAndNothingIsWritten() {
        // Perimetre plateforme : Hibernate y mettrait l'identifiant fictif de la plateforme
        assertThatThrownBy(() -> TenantContext.callAsPlatform(() -> transaction.execute(
                status -> queue.enqueue("FILE_SCAN", Map.of("n", 1)))))
                .isInstanceOf(IllegalStateException.class);
        // Sans perimetre
        assertThatThrownBy(() -> transaction.execute(status -> queue.enqueue("FILE_SCAN", Map.of("n", 1))))
                .isInstanceOf(IllegalStateException.class);

        assertThat(rows(agencyA)).isEmpty();
        assertThat(rows(agencyB)).isEmpty();
    }

    @Test
    void anInvalidTypeOrPayloadIsRefusedBeforeAnythingIsWritten() {
        Map<String, Object> withName = Map.of("fullName", "Jean Dupont");

        assertThatThrownBy(() -> inAgency(agencyA, () -> transaction.execute(status -> queue.enqueue("FILE_SCAN", withName))))
                .isInstanceOf(InvalidTaskPayloadException.class)
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("Jean Dupont"));
        for (String badType : new String[] {null, "", "file_scan", "FILE SCAN", "1FILE", "X".repeat(51)}) {
            assertThatThrownBy(() -> inAgency(agencyA, () -> transaction.execute(status -> queue.enqueue(badType, Map.of()))))
                    .isInstanceOf(InvalidTaskPayloadException.class);
        }

        assertThat(rows(agencyA)).isEmpty();
    }

    // ---- tache programmee (enqueueAt)

    @Test
    void aScheduledTaskKeepsItsDateAndIsNotClaimedBeforeIt() {
        Instant later = Instant.now().plusSeconds(3600).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        inAgency(agencyA, () -> transaction.execute(status -> queue.enqueueAt("LATER_TYPE", Map.of("n", 1), 3, later)));

        runner.runNow(100);

        Object[] row = rows(agencyA).get(0);
        assertThat(row[4]).isEqualTo("PENDING");
        assertThat(row[5]).isEqualTo(0);
        assertThat(toInstant(row[7])).isEqualTo(later);
    }

    @Test
    void aScheduledTaskWhoseDateHasPassedIsClaimed() {
        inAgency(agencyA, () -> transaction.execute(
                status -> queue.enqueueAt("LATER_TYPE", Map.of("n", 1), 3, Instant.now().minusSeconds(5))));

        runner.runNow(100);

        // Type sans gestionnaire : la prise en charge se voit a son echec definitif
        assertThat(rows(agencyA).get(0)[4]).isEqualTo("FAILED");
    }

    @Test
    void aScheduledTaskFollowsTheSameRules() {
        assertThatThrownBy(() -> inAgency(agencyA, () -> queue.enqueueAt("LATER_TYPE", Map.of(), 3, Instant.now())))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() -> inAgency(agencyA, () -> transaction.execute(
                status -> queue.enqueueAt("LATER_TYPE", Map.of("name", "Jean Dupont"), 3, Instant.now()))))
                .isInstanceOf(InvalidTaskPayloadException.class);
        assertThatThrownBy(() -> inAgency(agencyA, () -> transaction.execute(
                status -> queue.enqueueAt("LATER_TYPE", Map.of(), 101, Instant.now()))))
                .isInstanceOf(IllegalArgumentException.class);

        assertThat(rows(agencyA)).isEmpty();
    }

    // ---- aides

    static Instant toInstant(Object value) {
        return switch (value) {
            case Instant instant -> instant;
            case java.time.OffsetDateTime offset -> offset.toInstant();
            case Timestamp timestamp -> timestamp.toInstant();
            default -> throw new IllegalStateException("Type inattendu : " + value.getClass());
        };
    }

    private <T> T inAgency(AgencyId agency, Supplier<T> work) {
        return TenantContext.callAsAgency(agency, work);
    }

    /** id, agency_id, type, payload, status, attempts, max_attempts, run_after, locked_until, locked_by, last_error_code, finished_at. */
    @SuppressWarnings("unchecked")
    private List<Object[]> rows(AgencyId agency) {
        return TenantContext.callAsPlatform(() -> transaction.execute(status -> entityManager.createNativeQuery("""
                SELECT id, agency_id, type, payload::text, status, attempts, max_attempts, run_after, locked_until,
                       locked_by, last_error_code, finished_at
                FROM background_task WHERE agency_id = :a ORDER BY created_at, id
                """).setParameter("a", agency.value()).getResultList()));
    }
}
