package ma.agencysuite.shared.storage;

/** L'objet demande n'existe pas dans le stockage. */
public class ObjectNotFoundException extends StorageException {

    public ObjectNotFoundException() {
        super("Objet absent du stockage");
    }
}
