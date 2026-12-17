package ma.agencysuite.shared.tasks;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import jakarta.persistence.EntityManager;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.random.RandomGenerator;
import ma.agencysuite.TestcontainersConfiguration;
import ma.agencysuite.platform.PlatformTestData;
import ma.agencysuite.shared.security.Actor;
import ma.agencysuite.shared.security.ActorContext;
import ma.agencysuite.shared.tenant.AgencyId;
import ma.agencysuite.shared.tenant.TenantContext;
import ma.agencysuite.shared.tenant.TenantProbe;
import ma.agencysuite.shared.tenant.TenantProbeRepository;
import ma.agencysuite.shared.tenant.TenantScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Exécution des tâches (étape 6, lot 1b, 1.3 et 1.4) sur PostgreSQL réel : périmètre de l'agence de la tâche,
 * acteur SYSTEM, exécution unique sous {@code SKIP LOCKED}, reprises avec délai croissant (horloge injectée),
 * échec définitif, bail expiré, type inconnu, atomicité, journaux, purge, parallélisme borné, arrêt propre.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
class TaskRunnerTest {

    @Autowired
    private TaskClaimer claimer;
    @Autowired
    private BackgroundTaskRepository repository;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private TaskQueue queue;
    @Autowired
    private TenantProbeRepository probes;
    @Autowired
    private PlatformTestData data;
    @Autowired
    private TransactionTemplate transaction;
    @Autowired
    private EntityManager entityManager;
    @Autowired
    private ApplicationContext context;

    private final String suffix = PlatformTestData.randomSuffix();
    private AgencyId agencyA;
    private AgencyId agencyB;
    /**
     * Horloge injectée, PROCHE DE L'HEURE RÉELLE : la fonction SQL de prise en charge refuse une horloge éloignée de
     * plus de 5 minutes de celle de la base (V13). Elle démarre 30 secondes après l'heure la plus avancée de la
     * base et de la JVM, pour que les tâches enregistrées maintenant (run_after = heure de l'application) soient
     * prêtes ; les tests ne l'avancent que de quelques minutes au plus. Les longs délais de reprogrammation (30
     * minutes, 2 heures) se vérifient sur run_after, puis la tâche est rendue prête en SQL.
     */
    private MutableClock clock;
    private final List<TaskRunner> runners = new ArrayList<>();

    @BeforeEach
    void createTwoAgenciesAndTheClock() {
        agencyA = new AgencyId(data.createAgency("trun-a-" + suffix));
        agencyB = new AgencyId(data.createAgency("trun-b-" + suffix));
        Instant reference = DatabaseClock.now(transaction, entityManager);
        Instant jvm = Instant.now();
        clock = new MutableClock((reference.isAfter(jvm) ? reference : jvm).plusSeconds(30)
                .truncatedTo(ChronoUnit.MILLIS));
    }

    @AfterEach
    void cleanUp() {
        runners.forEach(TaskRunner::shutdown);
        data.deleteAgenciesWithSuffix(suffix);
    }

    // ---- perimetre et acteur

    @Test
    void aHandlerRunsInTheScopeOfItsTaskAgencyAsSystemAndSeesOnlyItsOwnData() {
        inAgency(agencyA, () -> probes.saveAll(List.of(new TenantProbe("A1"), new TenantProbe("A2"))));
        inAgency(agencyB, () -> probes.save(new TenantProbe("B1")));
        Map<UUID, Observed> seen = new ConcurrentHashMap<>();
        TaskHandler handler = handler("SCOPE_PROBE", context -> seen.put(context.taskId(), new Observed(
                TenantContext.requireAgency(), TenantContext.current().orElseThrow(), ActorContext.current(),
                probes.count(), context)));
        UUID taskA = enqueue(agencyA, "SCOPE_PROBE", Map.of("fileId", UUID.randomUUID().toString()));
        UUID taskB = enqueue(agencyB, "SCOPE_PROBE", Map.of("fileId", UUID.randomUUID().toString()));

        int executed = runner(handler).runNow(10);

        assertThat(executed).isEqualTo(2);
        Observed a = seen.get(taskA);
        Observed b = seen.get(taskB);
        assertThat(a.agency()).isEqualTo(agencyA);
        assertThat(b.agency()).isEqualTo(agencyB);
        // Perimetre d'AGENCE, jamais plateforme ; acteur SYSTEM
        assertThat(a.scope()).isEqualTo(new TenantScope.Agency(agencyA));
        assertThat(b.scope()).isEqualTo(new TenantScope.Agency(agencyB));
        assertThat(a.actor()).isEqualTo(Actor.SYSTEM);
        // Chacun ne voit que SES donnees
        assertThat(a.visibleProbes()).isEqualTo(2);
        assertThat(b.visibleProbes()).isEqualTo(1);
        // Contexte donne au gestionnaire
        assertThat(a.context().agencyId()).isEqualTo(agencyA);
        assertThat(a.context().type()).isEqualTo("SCOPE_PROBE");
        assertThat(a.context().attempt()).isEqualTo(1);
        assertThat(a.context().payload()).containsKey("fileId");
        assertThat(row(taskA).status()).isEqualTo("DONE");
        assertThat(row(taskB).status()).isEqualTo("DONE");
    }

    @Test
    void theClaimOpensNoScopeAndTheRunnerNeverLeavesTheAgencyScope() {
        enqueue(agencyA, "SCOPE_PROBE", Map.of("n", 1));
        List<String> scopesSeen = new ArrayList<>();
        TaskHandler handler = handler("SCOPE_PROBE", context -> scopesSeen.add(TenantContext.current()
                .map(scope -> scope.getClass().getSimpleName()).orElse("aucun")));

        runner(handler).runNow(5);

        assertThat(scopesSeen).containsExactly("Agency");
    }

    // ---- gestionnaire par phases

    @Test
    void aPhasedHandlerWorksWithoutTransactionAndItsConclusionIsAtomicWithDone() {
        List<Boolean> transactionDuringWork = new ArrayList<>();
        AtomicInteger conclusions = new AtomicInteger();
        PhasedTaskHandler handler = new PhasedTaskHandler() {
            @Override
            public String type() {
                return "PHASED";
            }

            @Override
            public Runnable work(TaskContext context) {
                transactionDuringWork.add(TransactionSynchronizationManager.isActualTransactionActive());
                probes.save(new TenantProbe("work"));
                return () -> {
                    probes.save(new TenantProbe("conclusion"));
                    if (conclusions.incrementAndGet() == 1) {
                        throw new TaskFailedException("CONCLUSION_FAILED");
                    }
                };
            }
        };
        UUID task = enqueue(agencyA, "PHASED", Map.of("n", 1));
        TaskRunner runner = runner(handler);

        runner.runNow(10);

        // Le travail reste, la conclusion est annulee avec la tache
        assertThat(row(task).status()).isEqualTo("PENDING");
        assertThat(row(task).lastErrorCode()).isEqualTo("CONCLUSION_FAILED");
        Supplier<Long> count = () -> probes.count();
        assertThat(TenantContext.callAsAgency(agencyA, count)).isEqualTo(1);

        clock.advance(Duration.ofSeconds(10));
        runner.runNow(10);

        assertThat(row(task).status()).isEqualTo("DONE");
        assertThat(TenantContext.callAsAgency(agencyA, count)).isEqualTo(3);
        assertThat(transactionDuringWork).containsExactly(false, false);
    }

    // ---- execution unique

    @Test
    void twoRunnersInParallelExecuteEachOfFiftyTasksExactlyOnce() throws Exception {
        List<UUID> ids = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            ids.add(enqueue(agencyA, "COUNT", Map.of("n", i)));
            ids.add(enqueue(agencyB, "COUNT", Map.of("n", i)));
        }
        Map<UUID, AtomicInteger> executions = new ConcurrentHashMap<>();
        TaskHandler handler = handler("COUNT", context -> {
            executions.computeIfAbsent(context.taskId(), id -> new AtomicInteger()).incrementAndGet();
            sleep(3);
        });
        TaskRunner first = runner(handler);
        TaskRunner second = runner(handler);
        AtomicInteger total = new AtomicInteger();

        Runnable loop = () -> {
            TaskRunner mine = Thread.currentThread().getName().endsWith("1") ? first : second;
            long deadline = System.nanoTime() + Duration.ofSeconds(60).toNanos();
            while (total.get() < 50 && System.nanoTime() < deadline) {
                int n = mine.runNow(5);
                total.addAndGet(n);
                if (n == 0) {
                    sleep(10);
                }
            }
        };
        Thread t1 = new Thread(loop, "loop-1");
        Thread t2 = new Thread(loop, "loop-2");
        t1.start();
        t2.start();
        t1.join();
        t2.join();

        assertThat(total.get()).isEqualTo(50);
        assertThat(executions).hasSize(50);
        assertThat(executions.values()).allSatisfy(count -> assertThat(count.get()).isEqualTo(1));
        assertThat(ids).allSatisfy(id -> assertThat(row(id).status()).isEqualTo("DONE"));
    }

    // ---- echecs, reprises, delais

    @Test
    void aFailedTaskIsRescheduledWithTheFirstDelayThenSucceeds() {
        AtomicInteger calls = new AtomicInteger();
        TaskHandler handler = handler("FLAKY", context -> {
            if (calls.incrementAndGet() == 1) {
                throw new TaskFailedException("SCAN_UNAVAILABLE");
            }
        });
        UUID task = enqueue(agencyA, "FLAKY", Map.of("n", 1));
        TaskRunner runner = runner(handler);
        Instant start = clock.instant();

        assertThat(runner.runNow(10)).isEqualTo(1);

        Row failed = row(task);
        assertThat(failed.status()).isEqualTo("PENDING");
        assertThat(failed.attempts()).isEqualTo(1);
        assertThat(failed.lastErrorCode()).isEqualTo("SCAN_UNAVAILABLE");
        assertThat(failed.runAfter()).isEqualTo(start.plusSeconds(10));        // 1er delai : 10 s (hasard fige a 0,5)
        assertThat(failed.lockedUntil()).isNull();
        assertThat(failed.lockedBy()).isNull();
        // Pas encore l'heure : rien n'est repris
        assertThat(runner.runNow(10)).isZero();
        clock.advance(Duration.ofSeconds(9));
        assertThat(runner.runNow(10)).isZero();
        clock.advance(Duration.ofSeconds(1));
        assertThat(runner.runNow(10)).isEqualTo(1);

        Row done = row(task);
        assertThat(done.status()).isEqualTo("DONE");
        assertThat(done.lastErrorCode()).isNull();
        assertThat(done.finishedAt()).isEqualTo(clock.instant());
        assertThat(calls.get()).isEqualTo(2);
    }

    @Test
    void failuresFollowTheGrowingDelaysThenTheTaskFailsForGood() {
        TaskHandler handler = handler("ALWAYS_FAILS", context -> {
            throw new TaskFailedException("ALWAYS_FAILS_CODE");
        });
        UUID task = enqueue(agencyA, "ALWAYS_FAILS", Map.of("n", 1));
        TaskRunner runner = runner(handler);
        List<Duration> expectedDelays = List.of(Duration.ofSeconds(10), Duration.ofMinutes(1), Duration.ofMinutes(5),
                Duration.ofMinutes(30));

        for (int failure = 1; failure <= 4; failure++) {
            Instant before = clock.instant();
            assertThat(runner.runNow(10)).as("echec " + failure).isEqualTo(1);
            Row row = row(task);
            assertThat(row.status()).isEqualTo("PENDING");
            assertThat(row.attempts()).isEqualTo(failure);
            assertThat(row.runAfter()).isEqualTo(before.plus(expectedDelays.get(failure - 1)));
            // Le delai n'est pas ecoule : rien n'est repris. Puis la tache est rendue prete en SQL, sans avancer
            // l'horloge de 30 minutes (la base refuse une horloge a plus de 5 minutes de la sienne, V13).
            assertThat(runner.runNow(10)).as("pas encore l'heure apres l'echec " + failure).isZero();
            makeReady(task);
        }
        assertThat(runner.runNow(10)).as("5e echec").isEqualTo(1);

        Row failedForGood = row(task);
        assertThat(failedForGood.status()).isEqualTo("FAILED");
        assertThat(failedForGood.attempts()).isEqualTo(5);
        assertThat(failedForGood.lastErrorCode()).isEqualTo("ALWAYS_FAILS_CODE");
        assertThat(failedForGood.finishedAt()).isNotNull();
        assertThat(failedForGood.lockedBy()).isNull();
        // Jamais reprise (la fonction ne prend que les PENDING et les RUNNING a bail expire)
        clock.advance(Duration.ofMinutes(2));
        assertThat(runner.runNow(10)).isZero();
        assertThat(row(task).status()).isEqualTo("FAILED");
    }

    // ---- rappel d'echec definitif (etape 6, lot 2a)

    /** Ce que le rappel d'echec definitif a observe. */
    private record HookObserved(AgencyId agency, TenantScope scope, Actor actor, String taskStatusSeenInDatabase,
            TaskContext context) {
    }

    private TaskHandler handlerWithFailureHook(String type, Consumer<TaskContext> hook) {
        return new TaskHandler() {
            @Override
            public String type() {
                return type;
            }

            @Override
            public void handle(TaskContext context) {
                throw new TaskFailedException("HOOK_PROBE_FAILURE");
            }

            @Override
            public void onFailedForGood(TaskContext context) {
                hook.accept(context);
            }
        };
    }

    @Test
    void theFailureHookRunsOnlyWhenTheTaskFailsForGoodInItsAgencyScopeAfterTheFailureIsRecorded() {
        List<HookObserved> calls = new ArrayList<>();
        TaskHandler handler = handlerWithFailureHook("HOOK_PROBE", context -> {
            Row seen = row(context.taskId());
            calls.add(new HookObserved(TenantContext.requireAgency(), TenantContext.current().orElseThrow(),
                    ActorContext.current(), seen.status(), context));
        });
        UUID task = inAgency(agencyA, () -> transaction.execute(status -> queue.enqueue("HOOK_PROBE",
                Map.of("fileId", UUID.randomUUID().toString()), 2)));
        TaskRunner runner = runner(handler);

        assertThat(runner.runNow(10)).isEqualTo(1);
        assertThat(calls).as("pas de rappel sur une simple reprise").isEmpty();
        assertThat(row(task).status()).isEqualTo("PENDING");

        makeReady(task);
        assertThat(runner.runNow(10)).isEqualTo(1);

        assertThat(calls).hasSize(1);
        HookObserved call = calls.get(0);
        assertThat(call.agency()).isEqualTo(agencyA);
        assertThat(call.scope()).isEqualTo(new TenantScope.Agency(agencyA));
        assertThat(call.actor()).isEqualTo(Actor.SYSTEM);
        assertThat(call.taskStatusSeenInDatabase()).as("l'echec est deja enregistre").isEqualTo("FAILED");
        assertThat(call.context().taskId()).isEqualTo(task);
        assertThat(call.context().attempt()).isEqualTo(2);
        assertThat(call.context().payload()).containsKey("fileId");
        assertThat(row(task).status()).isEqualTo("FAILED");
        // Une tache deja FAILED n'est jamais reprise : le rappel n'est appele qu'une fois
        assertThat(runner.runNow(10)).isZero();
        assertThat(calls).hasSize(1);
    }

    @Test
    void theFailureHookRunsInItsOwnTransactionAndItsWritesAreCommitted() {
        TaskHandler handler = handlerWithFailureHook("HOOK_WRITES", context -> probes.save(new TenantProbe("hook")));
        UUID task = inAgency(agencyA, () -> transaction.execute(status -> queue.enqueue("HOOK_WRITES",
                Map.of("n", 1), 1)));

        assertThat(runner(handler).runNow(10)).isEqualTo(1);

        assertThat(row(task).status()).isEqualTo("FAILED");
        assertThat(inAgency(agencyA, () -> probes.count())).isEqualTo(1);
    }

    @Test
    void aFailingHookNeverUndoesTheRecordedFailureAndItsOwnWritesAreRolledBack(CapturedOutput output) {
        TaskHandler handler = handlerWithFailureHook("HOOK_BROKEN", context -> {
            probes.save(new TenantProbe("must-not-survive"));
            throw new IllegalStateException("message-secret-du-rappel");
        });
        UUID task = inAgency(agencyA, () -> transaction.execute(status -> queue.enqueue("HOOK_BROKEN",
                Map.of("n", 1), 1)));

        assertThat(runner(handler).runNow(10)).isEqualTo(1);

        Row failed = row(task);
        assertThat(failed.status()).isEqualTo("FAILED");
        assertThat(failed.lastErrorCode()).isEqualTo("HOOK_PROBE_FAILURE");
        assertThat(inAgency(agencyA, () -> probes.count())).isZero();
        assertThat(output.getAll()).contains("Rappel d'echec definitif en erreur")
                .contains("IllegalStateException").doesNotContain("message-secret-du-rappel");
    }

    @Test
    void aHandlerWithoutAFailureHookIsUnaffected() {
        TaskHandler handler = handler("NO_HOOK", context -> {
            throw new TaskFailedException("NO_HOOK_FAILURE");
        });
        UUID task = inAgency(agencyA, () -> transaction.execute(status -> queue.enqueue("NO_HOOK", Map.of("n", 1),
                1)));

        assertThat(runner(handler).runNow(10)).isEqualTo(1);

        assertThat(row(task).status()).isEqualTo("FAILED");
    }

    @Test
    void theHookIsNotCalledForAnUnknownTypeNorForATaskThatSucceeds() {
        List<UUID> calls = new ArrayList<>();
        TaskHandler handler = new TaskHandler() {
            @Override
            public String type() {
                return "HOOK_SUCCEEDS";
            }

            @Override
            public void handle(TaskContext context) {
                // succes
            }

            @Override
            public void onFailedForGood(TaskContext context) {
                calls.add(context.taskId());
            }
        };
        UUID succeeding = enqueue(agencyA, "HOOK_SUCCEEDS", Map.of("n", 1));
        UUID unknown = enqueue(agencyA, "HOOK_UNKNOWN_TYPE", Map.of("n", 1));

        runner(handler).runNow(10);

        assertThat(row(succeeding).status()).isEqualTo("DONE");
        assertThat(row(unknown).status()).isEqualTo("FAILED");
        assertThat(calls).isEmpty();
    }

    @Test
    void aTypeWithoutHandlerFailsImmediatelyWithACode() {
        UUID task = enqueue(agencyA, "NO_SUCH_HANDLER", Map.of("n", 1));

        assertThat(runner().runNow(10)).isEqualTo(1);

        Row row = row(task);
        assertThat(row.status()).isEqualTo("FAILED");
        assertThat(row.lastErrorCode()).isEqualTo("UNKNOWN_TYPE");
        assertThat(row.attempts()).isEqualTo(1);
        clock.advance(Duration.ofMinutes(2));
        assertThat(runner().runNow(10)).isZero();
    }

    @Test
    void anyOtherExceptionIsAnUnexpectedErrorWithoutItsMessage() {
        TaskHandler handler = handler("BOOM", context -> {
            throw new IllegalStateException("message avec jean.dupont@example.test dedans");
        });
        UUID task = enqueue(agencyA, "BOOM", Map.of("n", 1));

        runner(handler).runNow(10);

        Row row = row(task);
        assertThat(row.status()).isEqualTo("PENDING");
        assertThat(row.lastErrorCode()).isEqualTo("UNEXPECTED_ERROR");
        assertThat(row.lastErrorCode()).doesNotContain("jean");
    }

    // ---- bail

    @Test
    void aTaskWhoseLeaseExpiredIsTakenAgainAndTheLostAttemptCounts() {
        UUID task = enqueue(agencyA, "LEASED", Map.of("n", 1));
        markRunning(task, "worker-dead", clock.instant().minusSeconds(600), 0);
        UUID stillLeased = enqueue(agencyA, "LEASED", Map.of("n", 2));
        markRunning(stillLeased, "worker-alive", clock.instant().plusSeconds(600), 0);
        List<Integer> attempts = new ArrayList<>();
        TaskHandler handler = handler("LEASED", context -> attempts.add(context.attempt()));

        int executed = runner(handler).runNow(10);

        assertThat(executed).isEqualTo(1);                                     // seule la tache au bail expire
        assertThat(attempts).containsExactly(2);                               // la tentative perdue compte
        assertThat(row(task).status()).isEqualTo("DONE");
        assertThat(row(task).attempts()).isEqualTo(1);
        assertThat(row(stillLeased).status()).isEqualTo("RUNNING");            // bail encore valide : intacte
        assertThat(row(stillLeased).lockedBy()).isEqualTo("worker-alive");
    }

    @Test
    void aTaskThatKeepsLosingItsLeaseEndsAsFailedInsteadOfBeingReplayedForever() {
        UUID task = enqueue(agencyA, "LEASED", Map.of("n", 1));
        markRunning(task, "worker-dead", clock.instant().minusSeconds(60), 4);   // 4 tentatives sur 5 perdues
        AtomicInteger calls = new AtomicInteger();

        int executed = runner(handler("LEASED", context -> calls.incrementAndGet())).runNow(10);

        assertThat(executed).isZero();
        assertThat(calls.get()).isZero();
        Row row = row(task);
        assertThat(row.status()).isEqualTo("FAILED");
        assertThat(row.lastErrorCode()).isEqualTo("LEASE_EXPIRED");
        assertThat(row.attempts()).isEqualTo(5);
    }

    @Test
    void whenTheLeaseIsLostDuringTheHandlerEverythingItDidIsRolledBack() {
        UUID task = enqueue(agencyA, "STOLEN", Map.of("n", 1));
        TaskHandler handler = handler("STOLEN", context -> {
            probes.save(new TenantProbe("ecrit-par-le-gestionnaire"));
            probes.flush();
            // Une autre instance reprend la tache pendant le travail, dans SA transaction (validee) : la fonction de
            // prise en charge incremente aussi version
            TransactionTemplate otherInstance = new TransactionTemplate(transactionManager);
            otherInstance.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            otherInstance.executeWithoutResult(status -> entityManager.createNativeQuery(
                    "UPDATE background_task SET locked_by = 'autre-instance', version = version + 1 WHERE id = :id")
                    .setParameter("id", context.taskId()).executeUpdate());
        });

        runner(handler).runNow(10);

        assertThat(inAgency(agencyA, () -> probes.count())).isZero();          // ecritures du gestionnaire annulees
        Row row = row(task);
        assertThat(row.status()).isEqualTo("RUNNING");                         // la tache est a l'autre instance
        assertThat(row.lockedBy()).isEqualTo("autre-instance");
        assertThat(row.attempts()).isZero();
    }

    @Test
    void whenTheLeaseIsLostDuringThePhasedWorkTheConclusionIsNotRun() {
        UUID task = enqueue(agencyA, "STOLEN_PHASED", Map.of("n", 1));
        AtomicInteger conclusions = new AtomicInteger();
        PhasedTaskHandler handler = new PhasedTaskHandler() {
            @Override
            public String type() {
                return "STOLEN_PHASED";
            }

            @Override
            public Runnable work(TaskContext context) {
                platform(() -> entityManager.createNativeQuery("UPDATE background_task "
                        + "SET locked_by = 'autre-instance', version = version + 1 WHERE id = :id")
                        .setParameter("id", context.taskId()).executeUpdate());
                return conclusions::incrementAndGet;
            }
        };

        runner(handler).runNow(10);

        assertThat(conclusions.get()).isZero();
        assertThat(row(task).status()).isEqualTo("RUNNING");
        assertThat(row(task).lockedBy()).isEqualTo("autre-instance");
    }

    // ---- atomicite

    @Test
    void aFailingHandlerLeavesNoWriteBehind() {
        UUID task = enqueue(agencyA, "WRITES_THEN_FAILS", Map.of("n", 1));
        TaskHandler handler = handler("WRITES_THEN_FAILS", context -> {
            probes.save(new TenantProbe("a-annuler"));
            probes.flush();
            throw new TaskFailedException("AFTER_WRITE");
        });

        runner(handler).runNow(10);

        assertThat(inAgency(agencyA, () -> probes.count())).isZero();
        assertThat(row(task).status()).isEqualTo("PENDING");
        assertThat(row(task).attempts()).isEqualTo(1);
    }

    @Test
    void aSuccessfulHandlerCommitsItsWritesWithTheDoneStatus() {
        UUID task = enqueue(agencyA, "WRITES", Map.of("n", 1));

        runner(handler("WRITES", context -> probes.save(new TenantProbe("ecrit")))).runNow(10);

        assertThat(inAgency(agencyA, () -> probes.count())).isEqualTo(1);
        assertThat(row(task).status()).isEqualTo("DONE");
    }

    // ---- journaux

    @Test
    void logsContainNeitherThePayloadNorTheExceptionMessage(CapturedOutput output) {
        UUID fileId = UUID.randomUUID();
        UUID task = enqueue(agencyA, "LOGGED", Map.of("fileId", fileId.toString(), "kind", "PASSPORT_SCAN"));
        TaskHandler handler = handler("LOGGED", context -> {
            throw new IllegalStateException("fichier de jean.dupont@example.test illisible");
        });

        runner(handler).runNow(10);

        String logs = output.getAll();
        assertThat(logs).contains("LOGGED", task.toString(), agencyA.toString(), "UNEXPECTED_ERROR",
                "IllegalStateException");
        assertThat(logs).doesNotContain(fileId.toString(), "PASSPORT_SCAN", "jean.dupont", "illisible");
    }

    @Test
    void successLogsCarryNoPayloadEither(CapturedOutput output) {
        UUID fileId = UUID.randomUUID();
        enqueue(agencyA, "LOGGED_OK", Map.of("fileId", fileId.toString()));

        runner(handler("LOGGED_OK", context -> { })).runNow(10);

        assertThat(output.getAll()).contains("Tache terminee").doesNotContain(fileId.toString());
    }

    // ---- purge

    @Test
    void thePurgeRemovesOnlyOldDoneTasksAndNeverFailedOnes() {
        UUID oldDone = enqueue(agencyA, "PURGE", Map.of("n", 1));
        UUID recentDone = enqueue(agencyA, "PURGE", Map.of("n", 2));
        UUID oldFailed = enqueue(agencyB, "PURGE", Map.of("n", 3));
        UUID pending = enqueue(agencyB, "PURGE", Map.of("n", 4));
        UUID running = enqueue(agencyB, "PURGE", Map.of("n", 5));
        markFinished(oldDone, "DONE", clock.instant().minus(Duration.ofDays(10)));
        markFinished(recentDone, "DONE", clock.instant().minus(Duration.ofDays(1)));
        markFinished(oldFailed, "FAILED", clock.instant().minus(Duration.ofDays(30)));
        markRunning(running, "worker-x", clock.instant().plusSeconds(600), 0);
        TaskRunner runner = runner();

        runner.purgeIfDue();

        assertThat(exists(oldDone)).isFalse();
        assertThat(exists(recentDone)).isTrue();
        assertThat(exists(oldFailed)).isTrue();
        assertThat(exists(pending)).isTrue();
        assertThat(exists(running)).isTrue();

        // Une seconde purge dans l'intervalle (1 h) ne fait rien ; apres l'intervalle, elle agit
        markFinished(recentDone, "DONE", clock.instant().minus(Duration.ofDays(9)));
        runner.purgeIfDue();
        assertThat(exists(recentDone)).isTrue();
        clock.advance(Duration.ofHours(1));
        runner.purgeIfDue();
        assertThat(exists(recentDone)).isFalse();
        assertThat(exists(oldFailed)).isTrue();
    }

    // ---- parallelisme borne, arret propre

    @Test
    void atMostConcurrencyTasksRunAtTheSameTimeAndTheNextOnesWaitForAFreeSlot() {
        for (int i = 0; i < 5; i++) {
            enqueue(agencyA, "SLOW", Map.of("n", i));
        }
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger running = new AtomicInteger();
        AtomicInteger maxRunning = new AtomicInteger();
        AtomicInteger finished = new AtomicInteger();
        TaskHandler handler = handler("SLOW", context -> {
            maxRunning.accumulateAndGet(running.incrementAndGet(), Math::max);
            awaitLatch(release);
            running.decrementAndGet();
            finished.incrementAndGet();
        });
        TaskRunner runner = runner(2, handler);

        assertThat(runner.pollAndSubmit()).isEqualTo(2);                       // deux places seulement
        assertThat(runner.pollAndSubmit()).isZero();                           // plus de place : rien n'est pris
        await().atMost(10, TimeUnit.SECONDS).until(() -> running.get() == 2);
        release.countDown();
        await().atMost(20, TimeUnit.SECONDS).until(() -> {
            runner.pollAndSubmit();
            return finished.get() == 5;
        });

        assertThat(maxRunning.get()).isEqualTo(2);
    }

    /**
     * Défense de l'exécuteur (correctif V16) : même si la prise en charge rend PLUS de tâches que de places (ici trois de
     * plus que demandé, comme le faisait la V13 avec des statistiques périmées), jamais plus de {@code concurrency}
     * tâches à la fois ; l'excédent est rendu (de nouveau prêt, aucune tentative perdue), journalisé par des nombres.
     */
    @Test
    void aClaimThatReturnsMoreTasksThanFreeSlotsNeverRunsMoreThanConcurrencyAndTheExcessIsGivenBack(
            CapturedOutput output) {
        List<UUID> tasks = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            tasks.add(enqueue(agencyA, "SLOW_EXCESS", Map.of("n", i)));
        }
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger running = new AtomicInteger();
        AtomicInteger maxRunning = new AtomicInteger();
        AtomicInteger finished = new AtomicInteger();
        TaskHandler handler = handler("SLOW_EXCESS", context -> {
            maxRunning.accumulateAndGet(running.incrementAndGet(), Math::max);
            awaitLatch(release);
            running.decrementAndGet();
            finished.incrementAndGet();
        });
        TaskRunner runner = runner(overClaiming(3), 2, handler);

        assertThat(runner.pollAndSubmit()).isEqualTo(2);                       // deux lancees ; les trois autres rendues
        await().atMost(10, TimeUnit.SECONDS).until(() -> running.get() == 2);

        assertThat(tasks).extracting(task -> row(task).status()).containsExactlyInAnyOrder("RUNNING", "RUNNING",
                "PENDING", "PENDING", "PENDING");
        assertThat(tasks).extracting(task -> row(task).attempts()).containsOnly(0);   // aucune tentative perdue
        assertThat(output.getAll()).contains("a rendu 5 tache(s) pour 2 demandee(s)");   // des nombres seulement

        release.countDown();
        await().atMost(20, TimeUnit.SECONDS).until(() -> {
            runner.pollAndSubmit();
            return finished.get() == 5;
        });
        assertThat(maxRunning.get()).isEqualTo(2);
        await().atMost(10, TimeUnit.SECONDS).until(() -> tasks.stream().allMatch(task -> "DONE".equals(row(task).status())));
        assertThat(tasks).extracting(task -> row(task).attempts()).containsOnly(0);
    }

    @Test
    void runNowExecutesAtMostTheRequestedNumberWhenTheClaimReturnsMoreAndGivesTheExcessBack() {
        List<UUID> tasks = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            tasks.add(enqueue(agencyA, "EXCESS_NOW", Map.of("n", i)));
        }
        AtomicInteger executed = new AtomicInteger();
        TaskRunner runner = runner(overClaiming(2), 4, handler("EXCESS_NOW", context -> executed.incrementAndGet()));

        assertThat(runner.runNow(2)).isEqualTo(2);

        assertThat(executed.get()).isEqualTo(2);
        assertThat(tasks).extracting(task -> row(task).status()).containsExactlyInAnyOrder("DONE", "DONE", "PENDING",
                "PENDING");
        assertThat(tasks).extracting(task -> row(task).lockedBy()).containsOnlyNulls();
        assertThat(tasks).extracting(task -> row(task).lockedUntil()).containsOnlyNulls();
    }

    @Test
    void anExcessTaskIsGivenBackInTheScopeOfItsOwnAgency() {
        // L'excedent est relu et rendu dans le perimetre de SON agence (aucun perimetre plateforme) : hors de ce
        // perimetre la RLS ne montrerait pas la tache et elle resterait RUNNING, ce que ce test detecterait
        UUID inA = enqueue(agencyA, "EXCESS_SCOPE", Map.of("n", 1));
        UUID inB = enqueue(agencyB, "EXCESS_SCOPE", Map.of("n", 2));
        AtomicInteger executed = new AtomicInteger();
        TaskRunner runner = runner(overClaiming(5), 1, handler("EXCESS_SCOPE", context -> executed.incrementAndGet()));

        assertThat(runner.runNow(1)).isEqualTo(1);

        assertThat(executed.get()).isEqualTo(1);
        assertThat(List.of(row(inA).status(), row(inB).status())).containsExactlyInAnyOrder("DONE", "PENDING");
        UUID given = "PENDING".equals(row(inA).status()) ? inA : inB;
        assertThat(row(given).attempts()).isZero();
        assertThat(row(given).lockedBy()).isNull();
    }

    @Test
    void aGracefulShutdownLetsRunningTasksFinishAndTakesNoNewOne() {
        UUID first = enqueue(agencyA, "SLOW_SHORT", Map.of("n", 1));
        AtomicInteger finished = new AtomicInteger();
        TaskHandler handler = handler("SLOW_SHORT", context -> {
            sleep(400);
            finished.incrementAndGet();
        });
        TaskRunner runner = runner(handler);
        assertThat(runner.pollAndSubmit()).isEqualTo(1);

        runner.shutdown();

        assertThat(finished.get()).isEqualTo(1);                               // la tache en cours est allee au bout
        assertThat(row(first).status()).isEqualTo("DONE");
        UUID second = enqueue(agencyA, "SLOW_SHORT", Map.of("n", 2));
        assertThat(runner.pollAndSubmit()).isZero();                           // plus de nouvelle prise
        assertThat(row(second).status()).isEqualTo("PENDING");
    }

    @Test
    void twoHandlersForTheSameTypeAreRefusedAtStartup() {
        TaskHandler one = handler("TWICE", context -> { });
        TaskHandler two = handler("TWICE", context -> { });

        assertThatThrownBy(() -> runner(one, two)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("TWICE");
    }

    @Test
    void theScheduledWorkerCanBeSwitchedOff() {
        // agencysuite.tasks.worker-enabled=false (configuration de test) : ni boucle planifiee ni planification
        assertThat(context.getBeanNamesForType(TaskPollingLoop.class)).isEmpty();
        assertThat(context.getBeanNamesForType(TaskSchedulingConfiguration.class)).isEmpty();
        assertThat(context.getBeanNamesForType(TaskRunner.class)).hasSize(1);   // l'execution a la main reste possible
    }

    @Test
    void theWorkerIdentifierContainsNeitherAHostNameNorAnAddress() {
        assertThat(TaskRunner.newWorkerId()).matches("worker-[0-9a-f]{8}");
        assertThat(runner().workerId()).matches("worker-[0-9a-f]{8}");
    }

    // ---- aides

    private TaskRunner runner(TaskHandler... handlers) {
        return runner(4, handlers);
    }

    /**
     * Fausse prise en charge qui rend {@code extra} tâches de plus que demandé (comportement de la V13 avec des
     * statistiques périmées, avant V16) : elle demande plus à la vraie fonction, qui passe donc plus de tâches en
     * {@code RUNNING} que l'exécuteur n'en a demandé.
     */
    private TaskClaimer overClaiming(int extra) {
        return new TaskClaimer() {
            @Override
            public List<ClaimedTask> claim(int limit, Instant now, Instant leaseUntil, String workerId) {
                return claimer.claim(limit + extra, now, leaseUntil, workerId);
            }

            @Override
            public int purgeFinished(Instant before) {
                return claimer.purgeFinished(before);
            }
        };
    }

    private TaskRunner runner(int concurrency, TaskHandler... handlers) {
        return runner(claimer, concurrency, handlers);
    }

    private TaskRunner runner(TaskClaimer taskClaimer, int concurrency, TaskHandler... handlers) {
        TaskProperties properties = new TaskProperties(false, Duration.ofSeconds(2), concurrency,
                Duration.ofMinutes(5), 5, Duration.ofDays(7), Duration.ofHours(1), Duration.ofSeconds(10));
        RandomGenerator half = new RandomGenerator() {
            @Override
            public long nextLong() {
                return 0;
            }

            @Override
            public double nextDouble() {
                return 0.5;                                                     // facteur exactement 1 : delais exacts
            }
        };
        TaskRunner runner = new TaskRunner(taskClaimer, repository, transactionManager, List.of(handlers), properties,
                clock, RetryPolicy.standard(half), TaskRunner.newWorkerId());
        runners.add(runner);
        return runner;
    }

    private static TaskHandler handler(String type, Consumer<TaskContext> body) {
        return new TaskHandler() {
            @Override
            public String type() {
                return type;
            }

            @Override
            public void handle(TaskContext context) {
                body.accept(context);
            }
        };
    }

    private UUID enqueue(AgencyId agency, String type, Map<String, Object> payload) {
        return inAgency(agency, () -> transaction.execute(status -> queue.enqueue(type, payload)));
    }

    private <T> T inAgency(AgencyId agency, Supplier<T> work) {
        return TenantContext.callAsAgency(agency, () -> transaction.execute(status -> work.get()));
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void awaitLatch(CountDownLatch latch) {
        try {
            latch.await(30, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Etat de la tache lu en SQL direct, perimetre plateforme. */
    private record Row(String status, int attempts, Instant runAfter, Instant lockedUntil, String lockedBy,
            String lastErrorCode, Instant finishedAt) {
    }

    private record Observed(AgencyId agency, TenantScope scope, Actor actor, long visibleProbes, TaskContext context) {
    }

    private Row row(UUID id) {
        Object[] r = platform(() -> {
            @SuppressWarnings("unchecked")
            List<Object[]> rows = entityManager.createNativeQuery("""
                    SELECT status, attempts, run_after, locked_until, locked_by, last_error_code, finished_at
                    FROM background_task WHERE id = :id
                    """).setParameter("id", id).getResultList();
            return rows.get(0);
        });
        return new Row((String) r[0], ((Number) r[1]).intValue(), TaskQueueTest.toInstant(r[2]),
                r[3] == null ? null : TaskQueueTest.toInstant(r[3]), (String) r[4], (String) r[5],
                r[6] == null ? null : TaskQueueTest.toInstant(r[6]));
    }

    private boolean exists(UUID id) {
        Number count = platform(() -> (Number) entityManager.createNativeQuery(
                "SELECT count(*) FROM background_task WHERE id = :id").setParameter("id", id).getSingleResult());
        return count.intValue() == 1;
    }

    /** Simule une instance qui a pris la tache puis est morte (ou est encore vivante : bail dans l'avenir). */
    private void markRunning(UUID id, String worker, Instant leaseUntil, int attempts) {
        platform(() -> entityManager.createNativeQuery("""
                UPDATE background_task SET status = 'RUNNING', locked_by = :w, locked_until = :until, attempts = :n
                WHERE id = :id
                """).setParameter("w", worker).setParameter("until", leaseUntil).setParameter("n", attempts)
                .setParameter("id", id).executeUpdate());
    }

    /** Rend une tache reprogrammee prete maintenant (run_after = heure de l'horloge injectee). */
    private void makeReady(UUID id) {
        platform(() -> entityManager.createNativeQuery("UPDATE background_task SET run_after = :t WHERE id = :id")
                .setParameter("t", clock.instant()).setParameter("id", id).executeUpdate());
    }

    private void markFinished(UUID id, String status, Instant finishedAt) {
        platform(() -> entityManager.createNativeQuery("""
                UPDATE background_task SET status = :s, finished_at = :t, locked_until = NULL, locked_by = NULL
                WHERE id = :id
                """).setParameter("s", status).setParameter("t", finishedAt).setParameter("id", id).executeUpdate());
    }

    private <T> T platform(Supplier<T> work) {
        return TenantContext.callAsPlatform(() -> transaction.execute(status -> work.get()));
    }
}
