package ma.agencysuite.shared.tasks;

/**
 * Gestionnaire d'un type de tâche : un bean Spring par type, découvert automatiquement par {@code TaskRunner}.
 *
 * <p><b>Contexte d'exécution</b> : le gestionnaire s'exécute dans le périmètre de l'<b>agence de la tâche</b>
 * ({@code TenantContext}, jamais le périmètre plateforme), avec l'acteur {@code SYSTEM} ({@code ActorContext}),
 * dans <b>sa propre transaction</b>, qui porte aussi le passage de la tâche à {@code DONE} : si le gestionnaire
 * échoue (exception), la transaction est annulée, ses écritures en base aussi, et la tâche est reprogrammée.
 *
 * <p><b>Rejouable sans effet double</b> : une tâche peut être exécutée deux fois (une instance meurt après le
 * travail et avant {@code DONE} ; un bail expire pendant un travail long). Un gestionnaire doit donc donner le
 * même résultat s'il s'exécute deux fois pour la même tâche : relire l'état de la donnée avant d'agir
 * (« déjà analysé ? »), écrire des états plutôt que des incréments, rendre idempotents les effets hors base
 * (stockage, courriel).
 *
 * <p><b>Échec</b> : lever {@link TaskFailedException} avec un code court (reprogrammation avec délai croissant, puis
 * {@code FAILED}). Toute autre exception est une erreur inattendue ({@code UNEXPECTED_ERROR}). Le message d'une
 * exception n'est <b>jamais</b> journalisé ni stocké : il peut contenir une donnée personnelle.
 */
public interface TaskHandler {

    /** Type de tâche pris en charge (majuscules, chiffres, soulignés), par exemple {@code FILE_SCAN}. Un seul gestionnaire par type. */
    String type();

    /** Traite la tâche. Voir la Javadoc de l'interface : périmètre, transaction, rejeu, échec. */
    void handle(TaskContext context);
}
