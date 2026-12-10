package ma.agencysuite.shared.tasks;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import ma.agencysuite.TestcontainersConfiguration;
import ma.agencysuite.platform.PlatformTestData;
import ma.agencysuite.shared.tenant.AgencyId;
import ma.agencysuite.shared.tenant.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * L'exécuteur planifié, activé (c'est le réglage par défaut) : une tâche enregistrée dans une transaction est prise
 * en charge et exécutée par le planificateur, sans appel manuel, dans le périmètre de son agence.
 */
@SpringBootTest(properties = {"agencysuite.tasks.worker-enabled=true", "agencysuite.tasks.poll-interval=200ms"})
@Import({TestcontainersConfiguration.class, TaskWorkerSchedulingTest.Handlers.class})
class TaskWorkerSchedulingTest {

    /** Gestionnaire de test, découvert par Spring comme un vrai : il note l'agence du périmètre où il s'exécute. */
    static final List<String> EXECUTIONS = new CopyOnWriteArrayList<>();

    @TestConfiguration(proxyBeanMethods = false)
    static class Handlers {
        @Bean
        TaskHandler scheduledProbeHandler() {
            return new TaskHandler() {
                @Override
                public String type() {
                    return "SCHEDULED_PROBE";
                }

                @Override
                public void handle(TaskContext context) {
                    EXECUTIONS.add(context.taskId() + "@" + TenantContext.requireAgency());
                }
            };
        }
    }

    @Autowired
    private TaskQueue queue;
    @Autowired
    private PlatformTestData data;
    @Autowired
    private TransactionTemplate transaction;
    @Autowired
    private EntityManager entityManager;
    @Autowired
    private org.springframework.context.ApplicationContext context;

    private final String suffix = PlatformTestData.randomSuffix();
    private AgencyId agency;

    @BeforeEach
    void createAgency() {
        agency = new AgencyId(data.createAgency("twork-" + suffix));
    }

    @AfterEach
    void cleanUp() {
        data.deleteAgenciesWithSuffix(suffix);
    }

    @Test
    void theScheduledWorkerExecutesATaskWithoutAnyManualCall() {
        assertThat(context.getBeanNamesForType(TaskPollingLoop.class)).hasSize(1);
        UUID task = TenantContext.callAsAgency(agency, () -> transaction.execute(
                status -> queue.enqueue("SCHEDULED_PROBE", Map.of("n", 1))));

        await().atMost(30, TimeUnit.SECONDS).until(() -> status(task).equals("DONE"));

        assertThat(EXECUTIONS).contains(task + "@" + agency);
    }

    private String status(UUID id) {
        return TenantContext.callAsPlatform(() -> transaction.execute(status -> (String) entityManager
                .createNativeQuery("SELECT status FROM background_task WHERE id = :id").setParameter("id", id)
                .getSingleResult()));
    }
}
