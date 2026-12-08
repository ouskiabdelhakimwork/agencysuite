package ma.agencysuite.shared.crypto;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Configuration du chiffrement (ADR-23).
 *
 * <p>{@code AGENCYSUITE_MASTER_KEY} : 32 octets aléatoires en Base64 (44 caractères), secret
 * d'environnement sans valeur par défaut, jamais dans le dépôt (en local : deploy/.env). Elle est
 * lue une fois au démarrage et ne figure dans aucun journal ni dans aucune réponse : pas de
 * validation Bean Validation sur ce champ (Spring en afficherait la valeur dans son message d'erreur),
 * le contrôle est fait par {@code EnvironmentMasterKeyProvider}, qui n'écrit jamais la valeur. Cette classe est
 * un enregistrement dont {@link #toString()} masque la clé.
 *
 * @param masterKeyVersion version de la clé maître courante (rotation future), 1 par défaut
 */
@ConfigurationProperties("agencysuite.crypto")
record CryptoProperties(String masterKey, @DefaultValue("1") int masterKeyVersion) {

    @Override
    public String toString() {
        return "CryptoProperties[masterKey=" + (masterKey == null || masterKey.isBlank() ? "<absente>" : "<definie>")
                + ", masterKeyVersion=" + masterKeyVersion + "]";
    }
}
