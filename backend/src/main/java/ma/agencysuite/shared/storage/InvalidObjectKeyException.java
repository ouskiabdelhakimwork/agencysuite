package ma.agencysuite.shared.storage;

/**
 * Cle d'objet refusee par {@link ObjectKeys}. Erreur de programmation de l'appelant : le message dit
 * la regle violee, jamais la cle elle-meme (elle peut venir d'une donnee externe).
 */
public class InvalidObjectKeyException extends IllegalArgumentException {

    public InvalidObjectKeyException(String reason) {
        super("Cle d'objet refusee : " + reason);
    }
}
