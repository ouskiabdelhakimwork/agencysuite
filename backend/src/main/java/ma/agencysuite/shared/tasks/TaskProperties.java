package ma.agencysuite.shared.tasks;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Réglages de la file de tâches (préfixe {@code agencysuite.tasks}). Aucun secret.
 *
 * @param workerEnabled {@code false} coupe l'exécuteur planifié (tests qui appellent l'exécution à la main) ;
 *        activé par défaut
 * @param pollInterval délai entre deux prises en charge (délai fixe après la fin de la précédente)
 * @param concurrency nombre maximal de tâches exécutées en même temps sur cette instance
 * @param lease durée du bail d'une tâche prise en charge : au-delà, une autre instance peut la reprendre (instance
 *        arrêtée en cours de route). Doit dépasser la durée normale d'une tâche ; de 1 seconde à 1 heure (la
 *        fonction SQL de prise en charge refuse un bail hors de ces bornes, V13)
 * @param maxAttempts nombre de tentatives avant {@code FAILED}
 * @param doneRetention durée de conservation des tâches {@code DONE} avant leur purge ({@code FAILED} jamais purgées) ;
 *        au moins 2 jours (la fonction SQL de purge refuse de supprimer ce qui date de moins d'un jour, V13 ; la
 *        marge absorbe l'écart d'horloge entre l'application et la base)
 * @param purgeInterval délai minimal entre deux purges
 * @param shutdownTimeout attente des tâches en cours à l'arrêt de l'application
 */
@ConfigurationProperties("agencysuite.tasks")
record TaskProperties(
        @DefaultValue("true") boolean workerEnabled,
        @DefaultValue("2s") Duration pollInterval,
        @DefaultValue("4") int concurrency,
        @DefaultValue("5m") Duration lease,
        @DefaultValue("5") int maxAttempts,
        @DefaultValue("7d") Duration doneRetention,
        @DefaultValue("1h") Duration purgeInterval,
        @DefaultValue("30s") Duration shutdownTimeout) {

    /** Nombre de tentatives : du réglage général, comme de l'enregistrement d'une tâche (de 1 à 100). */
    static final int MIN_ATTEMPTS = 1;
    static final int MAX_ATTEMPTS = 100;
    /** Bornes de la fonction SQL de prise en charge (V13) : un bail de 1 seconde à 1 heure. */
    static final Duration MIN_LEASE = Duration.ofSeconds(1);
    static final Duration MAX_LEASE = Duration.ofHours(1);
    /** La fonction SQL de purge refuse un seuil plus récent que 1 jour ; 2 jours laissent une marge d'horloge. */
    static final Duration MIN_DONE_RETENTION = Duration.ofDays(2);

    TaskProperties {
        if (concurrency < 1 || concurrency > 64) {
            throw new IllegalArgumentException("agencysuite.tasks.concurrency doit etre de 1 a 64");
        }
        if (maxAttempts < MIN_ATTEMPTS || maxAttempts > MAX_ATTEMPTS) {
            throw new IllegalArgumentException("agencysuite.tasks.max-attempts doit etre de 1 a 100");
        }
        for (Duration duration : new Duration[] {pollInterval, lease, doneRetention, purgeInterval, shutdownTimeout}) {
            if (duration.isNegative() || duration.isZero()) {
                throw new IllegalArgumentException("Les durees de agencysuite.tasks doivent etre positives");
            }
        }
        if (lease.compareTo(MIN_LEASE) < 0 || lease.compareTo(MAX_LEASE) > 0) {
            throw new IllegalArgumentException("agencysuite.tasks.lease doit etre de 1 seconde a 1 heure");
        }
        if (doneRetention.compareTo(MIN_DONE_RETENTION) < 0) {
            throw new IllegalArgumentException("agencysuite.tasks.done-retention doit etre d'au moins 2 jours");
        }
    }
}
