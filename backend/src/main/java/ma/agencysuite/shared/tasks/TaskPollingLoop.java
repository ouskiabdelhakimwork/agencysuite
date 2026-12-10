package ma.agencysuite.shared.tasks;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Exécuteur planifié de la file : toutes les {@code agencysuite.tasks.poll-interval} (délai fixe après la fin de la
 * précédente), prend les tâches prêtes dans la limite des places libres et lance la purge si elle est due.
 *
 * <p>Absent quand {@code agencysuite.tasks.worker-enabled=false} (tests qui appellent {@link TaskRunner#runNow} à la
 * main). Activé par défaut. Une erreur (base indisponible...) est journalisée par sa classe seulement, jamais par son
 * message, puis le cycle suivant réessaie.
 */
@Component
@ConditionalOnProperty(prefix = "agencysuite.tasks", name = "worker-enabled", havingValue = "true",
        matchIfMissing = true)
class TaskPollingLoop {

    private static final Logger LOG = LoggerFactory.getLogger(TaskPollingLoop.class);

    private final TaskRunner runner;

    TaskPollingLoop(TaskRunner runner) {
        this.runner = runner;
    }

    @Scheduled(fixedDelayString = "${agencysuite.tasks.poll-interval:2s}")
    void poll() {
        try {
            runner.pollAndSubmit();
            runner.purgeIfDue();
        } catch (RuntimeException e) {
            LOG.warn("File de taches : prise en charge impossible, nouvel essai au prochain cycle : exception={}",
                    e.getClass().getSimpleName());
        }
    }
}
