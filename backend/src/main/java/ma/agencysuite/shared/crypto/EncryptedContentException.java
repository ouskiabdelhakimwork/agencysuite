package ma.agencysuite.shared.crypto;

import java.io.IOException;

/**
 * Contenu chiffré illisible : en-tête invalide, version de clé inconnue, contenu tronqué ou altéré, ou
 * contenu lié à une autre agence ou à une autre clé d'objet. Aucun octet non authentifié n'a été livré
 * avant cette erreur ; les octets déjà lus (segments authentifiés qui précèdent) sont authentiques.
 */
public class EncryptedContentException extends IOException {

    public EncryptedContentException(String message) {
        super(message);
    }

    public EncryptedContentException(String message, Throwable cause) {
        super(message, cause);
    }
}
