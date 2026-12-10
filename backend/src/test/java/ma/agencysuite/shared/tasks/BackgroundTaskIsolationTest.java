package ma.agencysuite.shared.tasks;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import jakarta.persistence.EntityManager;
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
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Isolation de {@code background_task} (étape 6, lot 1b, 1.4) : l'agence A ne lit, ne compte, ne modifie ni ne
 * supprime les tâches de B. Deux barrières : filtre Hibernate ({@code @TenantId}) et RLS, qui bloque même du SQL
 * direct. Contraintes de cohérence de la table.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class BackgroundTaskIsolationTest {

    @Autowired
    private TaskQueue queue;
    @Autowired
    private BackgroundTaskRepository repository;
    @Autowired
    private PlatformTestData data;
    @Autowired
    private TransactionTemplate transaction;
    @Autowired
    private EntityManager entityManager;

    private final String suffix = PlatformTestData.randomSuffix();
    private AgencyId agencyA;
    private AgencyId agencyB;
    private UUID taskOfA;

    @BeforeEach
    void createTwoAgenciesWithTasks() {
        agencyA = new AgencyId(data.createAgency("tiso-a-" + suffix));
        agencyB = new AgencyId(data.createAgency("tiso-b-" + suffix));
        taskOfA = asAgency(agencyA, () -> queue.enqueue("FILE_SCAN", Map.of("n", 1)));
        asAgency(agencyA, () -> queue.enqueue("FILE_SCAN", Map.of("n", 2)));
        asAgency(agencyB, () -> queue.enqueue("FILE_SCAN", Map.of("n", 3)));
    }

    @AfterEach
    void deleteTestData() {
        data.deleteAgenciesWithSuffix(suffix);
    }

    @Test
    void eachAgencySeesAndCountsOnlyItsOwnTasksInSql() {
        Number seenByA = asAgencyQuery(agencyA, "SELECT count(*) FROM background_task");
        Number seenByB = asAgencyQuery(agencyB, "SELECT count(*) FROM background_task");
        Number withoutScope = transaction.execute(status -> (Number) entityManager
                .createNativeQuery("SELECT count(*) FROM background_task").getSingleResult());

        assertThat(seenByA.longValue()).isEqualTo(2);
        assertThat(seenByB.longValue()).isEqualTo(1);
        assertThat(withoutScope.longValue()).isZero();
    }

    @Test
    void anotherAgencyCannotModifyTheTasksInSql() {
        int updated = asAgencyUpdate(agencyB, "UPDATE background_task SET status = 'FAILED' WHERE id = :id", taskOfA);

        assertThat(updated).isZero();
        assertThat(asAgencyQuery(agencyA, "SELECT count(*) FROM background_task WHERE status = 'PENDING'").longValue())
                .isEqualTo(2);
    }

    /** Plus aucun code applicatif ne supprime une tache directement : la purge passe par la fonction (V13). */
    @Test
    void theApplicationRoleCanNeverDeleteATaskDirectly() {
        assertThatThrownBy(() -> asAgencyUpdate(agencyA, "DELETE FROM background_task WHERE id = :id", taskOfA))
                .rootCause().hasMessageContaining("permission denied");
        assertThatThrownBy(() -> TenantContext.callAsPlatform(() -> transaction.execute(status -> entityManager
                .createNativeQuery("DELETE FROM background_task").executeUpdate())))
                .rootCause().hasMessageContaining("permission denied");
    }

    @Test
    void databaseRefusesToWriteATaskForAnotherAgency() {
        assertThatThrownBy(() -> asAgency(agencyB, () -> entityManager.createNativeQuery("""
                INSERT INTO background_task (id, agency_id, type, status, max_attempts, run_after, created_at, updated_at, version)
                VALUES (:id, :a, 'FILE_SCAN', 'PENDING', 5, now(), now(), now(), 0)
                """).setParameter("id", UUID.randomUUID()).setParameter("a", agencyA.value()).executeUpdate()))
                .rootCause().hasMessageContaining("row-level security");
    }

    @Test
    void theRepositoryNeverReturnsATaskOfAnotherAgency() {
        assertThat(asAgency(agencyB, () -> repository.findById(taskOfA))).isEmpty();
        assertThat(asAgency(agencyB, () -> repository.findAll())).hasSize(1);
        assertThat(asAgency(agencyA, () -> repository.findById(taskOfA))).isPresent();
    }

    @Test
    void platformScopeSeesEveryTask() {
        Number seen = TenantContext.callAsPlatform(() -> transaction.execute(status -> (Number) entityManager
                .createNativeQuery("SELECT count(*) FROM background_task WHERE agency_id IN (:a, :b)")
                .setParameter("a", agencyA.value()).setParameter("b", agencyB.value()).getSingleResult()));

        assertThat(seen.longValue()).isEqualTo(3);
    }

    // ---- fonctions de prise en charge (V13)

    /**
     * Les deux seules operations qui traversent les agences : SECURITY DEFINER, chemin de recherche fige (pas de
     * detournement par un objet du meme nom dans un autre schema), EXECUTE retire a PUBLIC et accorde au seul role
     * applicatif.
     */
    @Test
    @SuppressWarnings("unchecked")
    void theCrossAgencyFunctionsAreSecurityDefinerWithAFixedSearchPathAndNotCallableByPublic() {
        List<Object[]> functions = TenantContext.callAsPlatform(() -> transaction.execute(status -> entityManager
                .createNativeQuery("""
                        SELECT proname, prosecdef, proconfig::text, proacl::text FROM pg_proc
                        WHERE proname IN ('claim_background_tasks', 'purge_background_tasks') ORDER BY proname
                        """).getResultList()));

        assertThat(functions).extracting(row -> row[0]).containsExactly("claim_background_tasks",
                "purge_background_tasks");
        for (Object[] function : functions) {
            assertThat(function[1]).as(function[0] + " : SECURITY DEFINER").isEqualTo(true);
            assertThat((String) function[2]).as(function[0] + " : chemin de recherche").contains("search_path=public, pg_temp");
            String acl = (String) function[3];
            assertThat(acl).as(function[0] + " : droits").contains("agencysuite_app=X/")
                    .doesNotStartWith("{=X").doesNotContain(",=X");
        }
    }

    @Test
    void theClaimFunctionOnlyReturnsIdentityTypeAndAttemptsNeverThePayload() {
        // Contrat etroit : quatre colonnes. La charge utile est relue par l'executeur dans le perimetre de l'agence.
        @SuppressWarnings("unchecked")
        List<Object> columns = TenantContext.callAsPlatform(() -> transaction.execute(status -> entityManager
                .createNativeQuery("""
                        SELECT a.attname FROM pg_proc p
                        CROSS JOIN LATERAL unnest(p.proargnames, p.proargmodes) WITH ORDINALITY AS a(attname, mode, n)
                        WHERE p.proname = 'claim_background_tasks' AND a.mode = 't' ORDER BY a.n
                        """).getResultList()));

        assertThat(columns).containsExactly("task_id", "task_agency_id", "task_type", "task_attempts");
    }

    // ---- contraintes de coherence

    @Test
    void aRunningTaskMustHaveALease() {
        assertThatThrownBy(() -> asAgencyUpdate(agencyA, "UPDATE background_task SET status = 'RUNNING' WHERE id = :id",
                taskOfA)).rootCause().hasMessageContaining("ck_background_task_lease");
    }

    @Test
    void aFinishedTaskMustHaveAFinishDateAndAnUnfinishedTaskMustNot() {
        assertThatThrownBy(() -> asAgencyUpdate(agencyA, "UPDATE background_task SET status = 'DONE' WHERE id = :id",
                taskOfA)).rootCause().hasMessageContaining("ck_background_task_finished");
        assertThatThrownBy(() -> asAgencyUpdate(agencyA,
                "UPDATE background_task SET finished_at = now() WHERE id = :id", taskOfA))
                .rootCause().hasMessageContaining("ck_background_task_finished");
    }

    @Test
    void theTypeAndStatusAreCodes() {
        assertThatThrownBy(() -> asAgencyUpdate(agencyA,
                "UPDATE background_task SET status = 'WAITING' WHERE id = :id", taskOfA))
                .rootCause().hasMessageContaining("background_task_status_check");
        assertThatThrownBy(() -> asAgency(agencyA, () -> entityManager.createNativeQuery("""
                INSERT INTO background_task (id, agency_id, type, status, max_attempts, run_after, created_at, updated_at, version)
                VALUES (:id, :a, 'file scan', 'PENDING', 5, now(), now(), now(), 0)
                """).setParameter("id", UUID.randomUUID()).setParameter("a", agencyA.value()).executeUpdate()))
                .rootCause().hasMessageContaining("background_task_type_check");
    }

    // ---- aides

    private <T> T asAgency(AgencyId agency, Supplier<T> work) {
        return TenantContext.callAsAgency(agency, () -> transaction.execute(status -> work.get()));
    }

    private Number asAgencyQuery(AgencyId agency, String sql) {
        return asAgency(agency, () -> (Number) entityManager.createNativeQuery(sql).getSingleResult());
    }

    private int asAgencyUpdate(AgencyId agency, String sql, UUID id) {
        return asAgency(agency, () -> entityManager.createNativeQuery(sql).setParameter("id", id).executeUpdate());
    }
}
