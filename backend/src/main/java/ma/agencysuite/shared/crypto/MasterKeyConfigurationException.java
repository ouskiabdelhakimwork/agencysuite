package ma.agencysuite.shared.crypto;

/**
 * Clé maître absente ou mal formée : l'application refuse de démarrer. Le message dit ce qui manque,
 * jamais la valeur reçue.
 */
public class MasterKeyConfigurationException extends IllegalStateException {

    public MasterKeyConfigurationException(String message) {
        super(message);
    }
}
