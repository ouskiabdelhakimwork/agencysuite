package ma.agencysuite.files.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Boucle de la maintenance des fichiers : un passage ({@link FileMaintenance#runOnce()}) toutes les
 * {@code agencysuite.files.maintenance-interval} (delai fixe apres la fin du precedent, premier passage apres un
 * intervalle). Absente quand {@code agencysuite.files.maintenance-enabled=false} (tests, qui appellent {@code runOnce}
 * a la main). Une erreur est journalisee par sa classe seulement, jamais par son message : le passage suivant reessaie.
 *
 * <p>La planification ({@code @EnableScheduling}) est activee par {@code FilesSchedulingConfiguration}, sous la meme
 * condition, sans dependre de l'executeur de taches.
 */
@Component
@ConditionalOnProperty(prefix = "agencysuite.files", name = "maintenance-enabled", havingValue = "true",
        matchIfMissing = true)
class FileMaintenanceScheduler {

    private static final Logger LOG = LoggerFactory.getLogger(FileMaintenanceScheduler.class);

    private final FileMaintenance maintenance;

    FileMaintenanceScheduler(FileMaintenance maintenance) {
        this.maintenance = maintenance;
    }

    @Scheduled(initialDelayString = "${agencysuite.files.maintenance-interval:15m}",
            fixedDelayString = "${agencysuite.files.maintenance-interval:15m}")
    void run() {
        try {
            maintenance.runOnce();
        } catch (RuntimeException e) {
            LOG.warn("Maintenance des fichiers : passage impossible, nouvel essai au prochain passage : exception={}",
                    e.getClass().getSimpleName());
        }
    }
}
