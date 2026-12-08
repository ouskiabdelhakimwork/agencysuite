package ma.agencysuite.shared.crypto;

import java.io.IOException;
import java.io.InputStream;
import java.util.Objects;
import ma.agencysuite.shared.storage.ObjectKeys;
import ma.agencysuite.shared.storage.ObjectNotFoundException;
import ma.agencysuite.shared.storage.ObjectStorage;
import ma.agencysuite.shared.storage.StorageException;
import ma.agencysuite.shared.tenant.AgencyId;
import ma.agencysuite.shared.tenant.TenantContext;
import org.springframework.stereotype.Service;

/**
 * Écrit et lit un objet <b>chiffré</b> avec la clé de l'agence (ADR-23) : chiffre en flux vers
 * {@link ObjectStorage#put}, déchiffre en flux depuis {@link ObjectStorage#get}. C'est ce service que le
 * module {@code files} utilise ; {@code ObjectStorage} seul reste possible pour un besoin non chiffré
 * (aucun au départ).
 *
 * <p>L'agence est <b>toujours</b> celle du périmètre courant ({@link TenantContext#requireAgency()}), et la
 * clé d'objet doit lui appartenir ({@code agencies/<agence>/...} ou {@code branding/<agence>/...}) : une
 * agence ne peut ni écrire, ni lire, ni supprimer sous le préfixe d'une autre. La clé d'objet fait aussi
 * partie des données associées du chiffrement.
 */
@Service
public class EncryptedObjectStore {

    private final ObjectStorage storage;
    private final AgencyCipher cipher;

    EncryptedObjectStore(ObjectStorage storage, AgencyCipher cipher) {
        this.storage = storage;
        this.cipher = cipher;
    }

    /**
     * Chiffre {@code plaintext} (exactement {@code plaintextLength} octets, que l'appelant ferme) et
     * l'enregistre sous {@code key}. Rien n'est enregistré si le flux est plus court ou plus long que
     * annoncé, ou si l'envoi échoue.
     *
     * @throws ma.agencysuite.shared.storage.StorageException si le stockage refuse l'objet
     */
    public void put(String key, InputStream plaintext, long plaintextLength) {
        AgencyId agency = requireOwnKey(key);
        Objects.requireNonNull(plaintext, "plaintext");
        try (InputStream encrypted = EncryptingInputStream.open(cipher, agency, key, plaintext, plaintextLength)) {
            storage.put(key, encrypted, cipher.ciphertextLength(plaintextLength));
        } catch (IOException e) {
            throw new StorageException("Chiffrement de l'objet impossible", e);
        }
    }

    /**
     * Flux du contenu déchiffré, à fermer par l'appelant. Une lecture échoue avec
     * {@link EncryptedContentException} si le contenu est altéré ; les octets déjà lus sont authentiques.
     *
     * @throws ObjectNotFoundException si l'objet n'existe pas
     * @throws AgencyKeysDestroyedException si les clés de l'agence ont été détruites
     * @throws EncryptedContentException si l'objet n'est pas un contenu chiffré lisible pour cette agence
     */
    public InputStream get(String key) throws IOException {
        AgencyId agency = requireOwnKey(key);
        InputStream stored = storage.get(key);
        try {
            return cipher.decryptingStream(agency, key, stored);
        } catch (IOException | RuntimeException e) {
            closeQuietly(stored, e);
            throw e;
        }
    }

    public void delete(String key) {
        requireOwnKey(key);
        storage.delete(key);
    }

    public boolean exists(String key) {
        requireOwnKey(key);
        return storage.exists(key);
    }

    /** Clé valide appartenant à l'agence du périmètre courant ; renvoie cette agence. */
    private static AgencyId requireOwnKey(String key) {
        AgencyId scoped = TenantContext.requireAgency();
        if (!ObjectKeys.agencyOf(key).equals(scoped)) {
            throw new AgencyScopeViolationException("La cle d'objet appartient a une autre agence que celle du "
                    + "perimetre courant");
        }
        return scoped;
    }

    private static void closeQuietly(InputStream stream, Throwable primary) {
        try {
            stream.close();
        } catch (IOException suppressed) {
            primary.addSuppressed(suppressed);
        }
    }
}
