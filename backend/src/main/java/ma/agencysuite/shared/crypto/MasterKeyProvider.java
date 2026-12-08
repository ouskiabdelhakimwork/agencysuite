package ma.agencysuite.shared.crypto;

import com.google.crypto.tink.Aead;

/**
 * Clé maître de l'application (ADR-23) : elle chiffre les clés de données des agences et rien d'autre.
 *
 * <p>L'interface expose une primitive de chiffrement ({@link Aead}) et jamais les octets de la cle :
 * un coffre de secrets (OpenBao) ou un KMS, qui ne revele jamais sa cle, se branchera plus tard en
 * fournissant son propre {@code Aead} (Tink sait en construire pour AWS KMS, Google Cloud KMS et Vault),
 * sans toucher au reste du code. Aujourd'hui : {@code EnvironmentMasterKeyProvider}.
 *
 * <p>Chaque cle de donnees enregistre la version de cle maitre qui l'a chiffree
 * ({@code master_key_version}) : la rotation de la cle maitre se fera en rechiffrant les seules cles
 * d'agence, jamais les contenus.
 */
public interface MasterKeyProvider {

    /** Version de la clé maître qui chiffre les nouvelles clés de données (1 ou plus). */
    int currentVersion();

    /**
     * Chiffrement authentifié de la clé maître de cette version.
     *
     * @throws IllegalStateException si cette version de clé maître n'est pas disponible
     */
    Aead aead(int version);
}
