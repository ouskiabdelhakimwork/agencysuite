package ma.agencysuite.shared.tasks;

/**
 * Gestionnaire dont le travail se fait <b>hors transaction</b>, pour ne pas garder une connexion pendant toute la tâche
 * quand il ouvre ses propres transactions (par exemple une par ligne d'un fichier).
 *
 * <p>{@link #work} s'exécute dans le périmètre de l'agence de la tâche, avec l'acteur {@code SYSTEM}, sans
 * transaction. Il rend la <b>conclusion</b>, exécutée ensuite dans la transaction qui passe la tâche à {@code DONE} :
 * les écritures de fin (état, tâche suivante) restent atomiques avec elle. Si la conclusion échoue, ce que
 * {@code work} a validé reste : {@code work} doit donc être rejouable sans effet double, comme tout gestionnaire.
 */
public interface PhasedTaskHandler extends TaskHandler {

    /** Travail hors transaction ; rend la conclusion, jamais {@code null}. */
    Runnable work(TaskContext context);

    /** Jamais appelé : l'exécuteur passe par {@link #work}. */
    @Override
    default void handle(TaskContext context) {
        throw new UnsupportedOperationException("Gestionnaire par phases : passer par work");
    }
}
