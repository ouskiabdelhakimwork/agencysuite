package ma.agencysuite.shared.tasks;

/**
 * Charge utile ou type de tâche refusé par {@link TaskQueue}. Erreur de programmation de l'appelant : le message
 * dit la règle violée, jamais la valeur refusée.
 */
public class InvalidTaskPayloadException extends IllegalArgumentException {

    public InvalidTaskPayloadException(String reason) {
        super("Tache refusee : " + reason);
    }
}
