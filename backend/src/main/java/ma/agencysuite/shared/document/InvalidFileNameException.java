package ma.agencysuite.shared.document;

/**
 * Nom de fichier refuse (vide, trop long, caractere de controle, separateur de chemin) : 400 invalid-file-name. Le
 * message ne reprend jamais le nom.
 */
public class InvalidFileNameException extends RuntimeException {

    public InvalidFileNameException(String reason) {
        super("Nom de fichier refuse : " + reason);
    }
}
