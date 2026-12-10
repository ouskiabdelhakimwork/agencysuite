package ma.agencysuite.shared.tasks;

/** État d'une tâche de la file ({@code background_task.status}). */
enum TaskStatus {

    /** En attente : prête dès que {@code run_after} est passé. */
    PENDING,

    /** Prise en charge par une instance, sous bail ({@code locked_until}). */
    RUNNING,

    /** Terminée avec succès. Supprimée par la purge après la durée de conservation. */
    DONE,

    /** Échec définitif (tentatives épuisées ou type inconnu). Conservée : à surveiller. */
    FAILED
}
