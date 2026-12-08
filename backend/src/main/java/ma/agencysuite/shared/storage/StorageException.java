package ma.agencysuite.shared.storage;

/**
 * Erreur du stockage objet (reseau, droits, serveur). Le message ne contient ni cle d'acces, ni
 * contenu, ni cle d'objet ; la cause (exception du SDK) est conservee pour le diagnostic.
 */
public class StorageException extends RuntimeException {

    public StorageException(String message, Throwable cause) {
        super(message, cause);
    }

    public StorageException(String message) {
        super(message);
    }
}
