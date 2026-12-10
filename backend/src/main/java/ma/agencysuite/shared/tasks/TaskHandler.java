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

    /**
     * Rappel unique quand la tâche passe <b>définitivement</b> en {@code FAILED} (dernière tentative en échec) :
     * permet à la donnée qui l'a déclenchée de refléter l'abandon (par exemple un fichier dont l'analyse n'a jamais
     * abouti passe en « analyse échouée »). Sans effet par défaut.
     *
     * <p>Exécuté dans le périmètre de l'agence de la tâche, avec l'acteur {@code SYSTEM}, dans <b>sa propre
     * transaction</b>, <b>après</b> l'enregistrement de l'échec : si ce rappel échoue (exception), l'échec de la tâche
     * reste enregistré, l'erreur est journalisée (nom de la classe de l'exception seulement) et rien d'autre ne change.
     * Il doit être rejouable sans effet double et ne relire la donnée que par les identifiants de la charge utile.
     *
     * <p><b>Non appelé</b> quand la tâche est passée en {@code FAILED} par la fonction SQL de prise en charge (bail
     * expiré à la dernière tentative, code {@code LEASE_EXPIRED}) ni pour un type inconnu : l'application n'est pas
     * dans la boucle. La donnée doit donc aussi pouvoir être rattrapée par un balayage.
     */
    default void onFailedForGood(TaskContext context) {
    }
}
