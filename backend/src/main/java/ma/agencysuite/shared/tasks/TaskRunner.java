package ma.agencysuite.shared.tasks;

import jakarta.annotation.PreDestroy;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.random.RandomGenerator;
import ma.agencysuite.shared.security.Actor;
import ma.agencysuite.shared.security.ActorContext;
import ma.agencysuite.shared.tasks.TaskClaimer.ClaimedTask;
import ma.agencysuite.shared.tenant.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Exécuteur de la file de tâches (ADR-10) : prend les tâches prêtes ({@link TaskClaimer}) et les exécute avec le
 * {@link TaskHandler} de leur type.
 *
 * <p><b>Périmètre</b> : chaque tâche s'exécute dans le périmètre de <b>son agence</b> ({@code TenantContext}), avec
 * l'acteur {@code SYSTEM}, dans <b>sa propre transaction</b> ; jamais en périmètre plateforme. Seule la prise en
 * charge ({@link TaskClaimer}) traverse les agences, par une fonction SQL à contrat étroit.
 *
 * <p><b>Atomicité</b> : le gestionnaire et le passage à {@code DONE} sont dans la même transaction. Si le
 * gestionnaire échoue, ses écritures en base sont annulées et l'échec est enregistré à part (une tentative de plus,
 * reprogrammation avec {@link RetryPolicy}, puis {@code FAILED}). Si le bail a été perdu entre-temps (une autre
 * instance a repris la tâche), la transaction est annulée et la tâche n'est pas touchée. Un
 * {@link PhasedTaskHandler} fait son travail avant, hors transaction : seule sa conclusion est atomique avec
 * {@code DONE}.
 *
 * <p><b>Journal</b> : type, identifiant de tâche, agence, tentative, code d'erreur et nom de la classe de
 * l'exception. Jamais la charge utile, jamais le message d'une exception (il peut contenir une donnée personnelle).
 *
 * <p><b>Parallélisme</b> : au plus {@code concurrency} tâches à la fois sur cette instance ({@link #pollAndSubmit()},
 * threads virtuels), <b>même si la prise en charge en rend trop</b> : l'excédent est rendu (voir
 * {@link #pollAndSubmit()}). {@link #runNow(int)} exécute en série dans le fil appelant (tests, exécution à la main).
 */
@Component
class TaskRunner {

    private static final Logger LOG = LoggerFactory.getLogger(TaskRunner.class);

    static final String UNKNOWN_TYPE = "UNKNOWN_TYPE";
    static final String UNEXPECTED_ERROR = "UNEXPECTED_ERROR";

    private final TaskClaimer claimer;
    private final BackgroundTaskRepository tasks;
    private final TransactionTemplate transaction;
    private final Map<String, TaskHandler> handlers;
    private final TaskProperties properties;
    private final Clock clock;
    private final RetryPolicy retryPolicy;
    private final String workerId;
    private final Semaphore slots;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private volatile boolean closing;
    private volatile Instant lastPurge;

    @Autowired
    TaskRunner(TaskClaimer claimer, BackgroundTaskRepository tasks, PlatformTransactionManager transactionManager,
            ObjectProvider<TaskHandler> handlers, TaskProperties properties, Clock clock) {
        this(claimer, tasks, transactionManager, handlers.orderedStream().toList(), properties, clock,
                RetryPolicy.standard(threadSafeRandom()), newWorkerId());
    }

    TaskRunner(TaskClaimer claimer, BackgroundTaskRepository tasks, PlatformTransactionManager transactionManager,
            List<TaskHandler> handlers, TaskProperties properties, Clock clock, RetryPolicy retryPolicy,
            String workerId) {
        this.claimer = claimer;
        this.tasks = tasks;
        this.transaction = new TransactionTemplate(transactionManager);
        this.handlers = byType(handlers);
        this.properties = properties;
        this.clock = clock;
        this.retryPolicy = retryPolicy;
        this.workerId = workerId;
        this.slots = new Semaphore(properties.concurrency());
    }

    /** Identifiant d'instance : aléatoire, ni nom de machine ni adresse. */
    static String newWorkerId() {
        return "worker-" + UUID.randomUUID().toString().substring(0, 8);
    }

    String workerId() {
        return workerId;
    }

    /**
     * Prend en charge jusqu'à autant de tâches qu'il reste de places (parmi {@code concurrency}) et les lance en
     * arrière-plan ; rend aussitôt. Sans effet une fois l'arrêt demandé.
     *
     * <p><b>Défense</b> : jamais plus de {@code concurrency} tâches à la fois, même si la prise en charge en rend
     * plus que demandé (défaut corrigé par la migration V16). Une place est prise sans attendre ({@code tryAcquire}) ;
     * une tâche sans place est <b>rendue</b> ({@link #giveBack}) au lieu d'attendre sous bail, ce qui lui ferait perdre
     * une tentative si le bail expirait avant son tour. Un avertissement donne les nombres (jamais de donnée).
     *
     * @return le nombre de tâches lancées (les tâches rendues ne comptent pas)
     */
    int pollAndSubmit() {
        if (closing) {
            return 0;
        }
        int free = slots.availablePermits();
        if (free == 0) {
            return 0;
        }
        Instant now = clock.instant();
        List<ClaimedTask> claimed = claimer.claim(free, now, now.plus(properties.lease()), workerId);
        warnIfTooMany(free, claimed.size());
        List<ClaimedTask> surplus = new ArrayList<>();
        for (ClaimedTask task : claimed) {
            if (!slots.tryAcquire()) {
                surplus.add(task);
                continue;
            }
            try {
                executor.execute(() -> {
                    try {
                        execute(task);
                    } finally {
                        slots.release();
                    }
                });
            } catch (RejectedExecutionException e) {
                // Arret en cours : la tache reste RUNNING, une instance la reprendra a l'expiration du bail
                slots.release();
            }
        }
        giveBack(surplus);
        return claimed.size() - surplus.size();
    }

    /**
     * Prend en charge jusqu'à {@code limit} tâches et les exécute l'une après l'autre dans le fil appelant. Si la
     * prise en charge en rend plus que {@code limit}, l'excédent est rendu sans être exécuté (comme pour
     * {@link #pollAndSubmit()}).
     *
     * @return le nombre de tâches exécutées
     */
    int runNow(int limit) {
        Instant now = clock.instant();
        List<ClaimedTask> claimed = claimer.claim(limit, now, now.plus(properties.lease()), workerId);
        warnIfTooMany(limit, claimed.size());
        int toRun = Math.min(limit, claimed.size());
        for (ClaimedTask task : claimed.subList(0, toRun)) {
            execute(task);
        }
        giveBack(claimed.subList(toRun, claimed.size()));
        return toRun;
    }

    private void warnIfTooMany(int requested, int returned) {
        if (returned > requested) {
            LOG.warn("File de taches : la prise en charge a rendu {} tache(s) pour {} demandee(s) ; l'exces est rendu",
                    returned, requested);
        }
    }

    /**
     * Rend les tâches prises en trop : de nouveau {@code PENDING} et prêtes tout de suite, sans tentative comptée.
     * Chacune est relue et modifiée <b>dans le périmètre de sa propre agence</b>, comme à la fin d'une exécution
     * (aucun périmètre plateforme, aucune nouvelle fonction SQL). Si cela échoue (base indisponible), la tâche reste
     * {@code RUNNING} et sera reprise à l'expiration du bail, comme une instance morte.
     */
    private void giveBack(List<ClaimedTask> surplus) {
        for (ClaimedTask task : surplus) {
            try {
                TenantContext.runAsAgency(task.agencyId(), () -> ActorContext.runAs(Actor.SYSTEM,
                        () -> transaction.executeWithoutResult(status -> tasks.findById(task.id())
                                .filter(found -> found.isRunningFor(workerId)).ifPresent(BackgroundTask::giveBack))));
            } catch (RuntimeException e) {
                LOG.error("Tache en trop non rendue (erreur du systeme) : type={}, tache={}, agence={}, exception={}",
                        task.type(), task.id(), task.agencyId(), e.getClass().getSimpleName());
            }
        }
    }

    /** Supprime les tâches {@code DONE} plus anciennes que la durée de conservation, au plus une fois par intervalle. */
    void purgeIfDue() {
        Instant now = clock.instant();
        Instant last = lastPurge;
        if (last != null && now.isBefore(last.plus(properties.purgeInterval()))) {
            return;
        }
        lastPurge = now;
        int purged = claimer.purgeFinished(now.minus(properties.doneRetention()));
        if (purged > 0) {
            LOG.info("File de taches : {} tache(s) terminee(s) purgee(s)", purged);
        }
    }

    /** Arrêt propre : plus de nouvelle prise ; tâches en cours terminées, ou rendues à l'expiration de leur bail. */
    @PreDestroy
    void shutdown() {
        closing = true;
        executor.shutdown();
        try {
            if (!executor.awaitTermination(properties.shutdownTimeout().toMillis(), TimeUnit.MILLISECONDS)) {
                LOG.warn("File de taches : des taches sont encore en cours a l'arret, rendues a l'expiration du bail");
                executor.shutdownNow();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            executor.shutdownNow();
        }
    }

    // ---- execution d'une tache

    private void execute(ClaimedTask task) {
        try {
            TenantContext.runAsAgency(task.agencyId(), () -> ActorContext.runAs(Actor.SYSTEM, () -> run(task)));
        } catch (RuntimeException e) {
            // Erreur hors gestionnaire (base indisponible...) : la tache reste RUNNING, reprise a l'expiration du bail
            LOG.error("Tache abandonnee (erreur du systeme) : type={}, tache={}, agence={}, exception={}",
                    task.type(), task.id(), task.agencyId(), e.getClass().getSimpleName());
        }
    }

    private void run(ClaimedTask task) {
        TaskHandler handler = handlers.get(task.type());
        int attempt = task.failedAttempts() + 1;
        if (handler == null) {
            failForGood(task, attempt, UNKNOWN_TYPE);
            return;
        }
        try {
            Runnable conclusion = handler instanceof PhasedTaskHandler phased
                    ? phased.work(context(task, attempt, transaction.execute(status -> leased(task).getPayload())))
                    : null;
            transaction.executeWithoutResult(status -> {
                BackgroundTask row = leased(task);
                if (conclusion == null) {
                    handler.handle(context(task, attempt, row.getPayload()));
                } else {
                    conclusion.run();
                }
                row.markDone(clock.instant());
            });
            LOG.info("Tache terminee : type={}, tache={}, agence={}, tentative={}", task.type(), task.id(),
                    task.agencyId(), attempt);
        } catch (LeaseLostException | OptimisticLockingFailureException e) {
            // Une autre instance a repris la tache : la transaction est annulee, la tache n'est pas touchee
            LOG.warn("Tache non terminee, bail perdu : type={}, tache={}, agence={}, tentative={}", task.type(),
                    task.id(), task.agencyId(), attempt);
        } catch (RuntimeException e) {
            Map<String, Object> payloadOfFailedTask = recordFailure(task, attempt, errorCode(e),
                    e.getClass().getSimpleName());
            if (payloadOfFailedTask != null) {
                notifyFailedForGood(handler, task, attempt, payloadOfFailedTask);
            }
        }
    }

    /** La ligne de la tâche, si son bail est toujours à cette instance. */
    private BackgroundTask leased(ClaimedTask task) {
        return tasks.findById(task.id()).filter(found -> found.isRunningFor(workerId))
                .orElseThrow(LeaseLostException::new);
    }

    private static TaskContext context(ClaimedTask task, int attempt, Map<String, Object> payload) {
        return new TaskContext(task.id(), task.agencyId(), task.type(), payload, attempt);
    }

    /**
     * Une tentative de plus ; reprogrammation avec délai croissant, ou {@code FAILED} si les tentatives sont épuisées.
     *
     * @return la charge utile de la tâche si elle vient de passer définitivement en {@code FAILED} (pour le rappel
     *         {@link TaskHandler#onFailedForGood}) ; {@code null} si elle est reprogrammée ou si le bail est perdu
     */
    private Map<String, Object> recordFailure(ClaimedTask task, int attempt, String code, String exceptionClass) {
        return transaction.execute(status -> {
            BackgroundTask row = tasks.findById(task.id()).filter(found -> found.isRunningFor(workerId)).orElse(null);
            if (row == null) {
                LOG.warn("Echec non enregistre, bail perdu : type={}, tache={}, agence={}", task.type(), task.id(),
                        task.agencyId());
                return null;
            }
            Instant now = clock.instant();
            int failed = row.getAttempts() + 1;
            boolean last = failed >= row.getMaxAttempts();
            Instant next = last ? null : now.plus(retryPolicy.delayAfter(failed));
            row.markAttemptFailed(now, code, next);
            if (last) {
                LOG.error("Tache en echec definitif : type={}, tache={}, agence={}, tentative={}/{}, code={}, "
                        + "exception={}", task.type(), task.id(), task.agencyId(), attempt, row.getMaxAttempts(),
                        code, exceptionClass);
                return row.getPayload();
            }
            LOG.warn("Tache en echec, reprogrammee : type={}, tache={}, agence={}, tentative={}/{}, code={}, "
                    + "exception={}, prochaine_tentative={}", task.type(), task.id(), task.agencyId(), attempt,
                    row.getMaxAttempts(), code, exceptionClass, next);
            return null;
        });
    }

    /**
     * Rappel d'échec définitif, dans sa propre transaction et après l'enregistrement de l'échec : une erreur du
     * rappel est journalisée (classe de l'exception seulement) et n'annule jamais l'échec déjà enregistré.
     */
    private void notifyFailedForGood(TaskHandler handler, ClaimedTask task, int attempt, Map<String, Object> payload) {
        try {
            transaction.executeWithoutResult(status ->
                    handler.onFailedForGood(new TaskContext(task.id(), task.agencyId(), task.type(), payload, attempt)));
        } catch (RuntimeException e) {
            LOG.error("Rappel d'echec definitif en erreur : type={}, tache={}, agence={}, exception={}", task.type(),
                    task.id(), task.agencyId(), e.getClass().getSimpleName());
        }
    }

    /** Echec definitif immediat (type inconnu) : aucune nouvelle tentative. */
    private void failForGood(ClaimedTask task, int attempt, String code) {
        transaction.executeWithoutResult(status -> {
            BackgroundTask row = tasks.findById(task.id()).filter(found -> found.isRunningFor(workerId)).orElse(null);
            if (row == null) {
                return;
            }
            row.markFailedForGood(clock.instant(), code);
            LOG.error("Tache en echec definitif : type={}, tache={}, agence={}, tentative={}, code={}", task.type(),
                    task.id(), task.agencyId(), attempt, code);
        });
    }

    /** Code court : celui du gestionnaire, sinon une erreur inattendue. Jamais le message de l'exception. */
    private static String errorCode(RuntimeException error) {
        return error instanceof TaskFailedException failed ? failed.code() : UNEXPECTED_ERROR;
    }

    private static Map<String, TaskHandler> byType(List<TaskHandler> handlers) {
        Map<String, TaskHandler> byType = new HashMap<>();
        for (TaskHandler handler : handlers) {
            TaskHandler previous = byType.put(handler.type(), handler);
            if (previous != null) {
                throw new IllegalStateException("Deux gestionnaires pour le type de tache " + handler.type() + " : "
                        + previous.getClass().getName() + " et " + handler.getClass().getName());
            }
        }
        return Map.copyOf(byType);
    }

    /** Hasard partageable entre fils : chaque appel passe par le générateur du fil courant. */
    private static RandomGenerator threadSafeRandom() {
        return new RandomGenerator() {
            @Override
            public long nextLong() {
                return ThreadLocalRandom.current().nextLong();
            }

            @Override
            public double nextDouble() {
                return ThreadLocalRandom.current().nextDouble();
            }
        };
    }

    /** Le bail de la tâche n'est plus à cette instance. */
    private static final class LeaseLostException extends RuntimeException {
        LeaseLostException() {
            super("Bail perdu", null, false, false);
        }
    }
}
