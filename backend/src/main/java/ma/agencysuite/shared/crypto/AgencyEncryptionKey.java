package ma.agencysuite.shared.crypto;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.Instant;
import ma.agencysuite.shared.persistence.AgencyScopedEntity;

/**
 * Clé de données d'une agence (ADR-23), stockée <b>chiffrée par la clé maître</b> ({@code wrapped_key} :
 * jeu de clés Tink chiffré). Jamais en clair en base, jamais dans un journal.
 *
 * <p>Une seule clé active par agence (index unique partiel, migration V12). {@code key_version} figure
 * dans chaque contenu chiffré : la rotation d'une clé d'agence ne demande pas de tout rechiffrer.
 * Crypto-destruction (ADR-33) : la clé enveloppée est effacée, la ligne reste avec {@code destroyed_at}.
 * Une ligne n'est jamais supprimée (le rôle applicatif n'a pas le droit DELETE).
 *
 * <p>Hérite de {@link AgencyScopedEntity} : Hibernate remplit et filtre {@code agency_id} ; le code ne
 * le manipule jamais.
 */
@Entity
@Table(name = "agency_encryption_key")
public class AgencyEncryptionKey extends AgencyScopedEntity {

    @Column(name = "key_version", nullable = false, updatable = false)
    private int keyVersion;

    /** Nul seulement une fois la clé détruite. */
    @Column(name = "wrapped_key")
    private byte[] wrappedKey;

    @Column(name = "master_key_version", nullable = false)
    private int masterKeyVersion;

    @Column(name = "retired_at")
    private Instant retiredAt;

    @Column(name = "destroyed_at")
    private Instant destroyedAt;

    protected AgencyEncryptionKey() {
        // pour JPA
    }

    private AgencyEncryptionKey(int keyVersion, byte[] wrappedKey, int masterKeyVersion, Instant destroyedAt) {
        this.keyVersion = keyVersion;
        this.wrappedKey = wrappedKey;
        this.masterKeyVersion = masterKeyVersion;
        this.destroyedAt = destroyedAt;
    }

    /** Nouvelle clé active. */
    static AgencyEncryptionKey active(int keyVersion, byte[] wrappedKey, int masterKeyVersion) {
        return new AgencyEncryptionKey(keyVersion, wrappedKey.clone(), masterKeyVersion, null);
    }

    /**
     * Ligne « détruite » créée pour une agence qui n'avait encore aucune clé : elle empêche qu'une clé
     * soit créée plus tard pour une agence dont les clés ont été détruites.
     */
    static AgencyEncryptionKey destroyedPlaceholder(int masterKeyVersion, Instant now) {
        return new AgencyEncryptionKey(1, null, masterKeyVersion, now);
    }

    /** Efface la clé enveloppée et date la destruction. Sans effet si elle est déjà détruite. */
    void destroy(Instant now) {
        if (destroyedAt == null) {
            wrappedKey = null;
            destroyedAt = now;
        }
    }

    public int getKeyVersion() {
        return keyVersion;
    }

    byte[] wrappedKey() {
        return wrappedKey == null ? null : wrappedKey.clone();
    }

    public int getMasterKeyVersion() {
        return masterKeyVersion;
    }

    public Instant getRetiredAt() {
        return retiredAt;
    }

    public Instant getDestroyedAt() {
        return destroyedAt;
    }

    public boolean isDestroyed() {
        return destroyedAt != null;
    }
}
