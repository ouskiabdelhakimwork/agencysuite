package ma.agencysuite.shared.crypto;

/** Échec inattendu de la bibliothèque de chiffrement (clé illisible, clé maître inadaptée...). */
public class CryptoFailureException extends RuntimeException {

    public CryptoFailureException(String message, Throwable cause) {
        super(message, cause);
    }
}
