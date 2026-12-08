package ma.agencysuite.shared.crypto;

import com.google.crypto.tink.Aead;
import com.google.crypto.tink.KeysetHandle;
import com.google.crypto.tink.RegistryConfiguration;
import com.google.crypto.tink.StreamingAead;
import com.google.crypto.tink.TinkProtoKeysetFormat;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import ma.agencysuite.shared.tenant.AgencyId;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Clés de données des agences : création à la première utilisation, lecture, destruction.
 *
 * <p>Enveloppe (ADR-23) : la clé de données est un jeu de clés Tink (une clé Streaming AEAD
 * AES-256-GCM-HKDF) sérialisé puis chiffré par la clé maître avec {@code TinkProtoKeysetFormat}
 * (documentation Tink, « Manage Keys »). Les données associées de cette enveloppe lient la clé à son
 * agence et à ses versions : une enveloppe recopiée dans la ligne d'une autre agence ne s'ouvre pas.
 *
 * <p>N'ouvre aucun périmètre : tout passe par l'agence du périmètre de l'appelant (filtre Hibernate et
 * RLS). Le contrôle « l'agence demandée est celle du périmètre » est fait par {@link AgencyCipher}.
 *
 * <p>Création concurrente de la première clé : chaque appelant tente l'insertion dans sa propre
 * transaction courte ; l'index unique partiel {@code uk_agency_encryption_key_active} n'en laisse passer
 * qu'une, les autres relisent la clé gagnante. Aucune clé n'est gardée en mémoire entre deux appels : une
 * destruction prend effet immédiatement, même avec plusieurs instances.
 */
@Component
class AgencyKeyring {

    /** Contraintes dont la violation signale qu'une autre transaction a créé la première clé. */
    private static final List<String> CREATION_RACE_CONSTRAINTS =
            List.of("uk_agency_encryption_key_active", "uk_agency_encryption_key_version");

    /** Clé de données déballée : sa version et la primitive de chiffrement en flux. */
    record DataKey(int version, StreamingAead primitive) {
    }

    private final AgencyEncryptionKeyRepository keys;
    private final MasterKeyProvider masterKeys;
    private final TransactionTemplate joinOrOpen;
    private final TransactionTemplate alwaysNew;

    AgencyKeyring(AgencyEncryptionKeyRepository keys, MasterKeyProvider masterKeys,
            PlatformTransactionManager transactionManager) {
        TinkRuntime.ensureRegistered();
        this.keys = keys;
        this.masterKeys = masterKeys;
        this.joinOrOpen = new TransactionTemplate(transactionManager);
        this.alwaysNew = new TransactionTemplate(transactionManager);
        this.alwaysNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /**
     * Clé active de l'agence courante, créée si l'agence n'en a pas encore.
     *
     * @throws AgencyKeysDestroyedException si les clés de l'agence ont été détruites
     */
    DataKey activeKey(AgencyId agency) {
        DataKey existing = joinOrOpen.execute(status -> keys.findFirstByRetiredAtIsNullAndDestroyedAtIsNull()
                .map(row -> unwrap(agency, row)).orElse(null));
        if (existing != null) {
            return existing;
        }
        return createFirstKey(agency);
    }

    /**
     * Clé de cette version, pour déchiffrer un contenu.
     *
     * @throws AgencyKeysDestroyedException si la clé a été détruite
     * @throws EncryptedContentException si l'agence n'a aucune clé de cette version
     */
    DataKey key(AgencyId agency, int version) throws EncryptedContentException {
        Optional<DataKey> found = joinOrOpen.execute(status -> keys.findByKeyVersion(version).map(row -> {
            if (row.isDestroyed()) {
                throw new AgencyKeysDestroyedException();
            }
            return unwrap(agency, row);
        }));
        return found.orElseThrow(() -> new EncryptedContentException("Version de cle inconnue pour cette agence"));
    }

    /**
     * Détruit toutes les clés de l'agence courante, dans la transaction de l'appelant. Sans clé, crée une
     * ligne « détruite » : l'agence ne pourra plus jamais en obtenir.
     *
     * @return le nombre de clés détruites, ou -1 si l'agence n'avait aucune clé et qu'une ligne
     *         « détruite » a été créée ; 0 si tout était déjà détruit
     */
    int destroyAll() {
        List<AgencyEncryptionKey> rows = keys.findAll();
        Instant now = Instant.now();
        if (rows.isEmpty()) {
            keys.save(AgencyEncryptionKey.destroyedPlaceholder(masterKeys.currentVersion(), now));
            return -1;
        }
        int destroyed = 0;
        for (AgencyEncryptionKey row : rows) {
            if (!row.isDestroyed()) {
                row.destroy(now);
                destroyed++;
            }
        }
        return destroyed;
    }

    private DataKey createFirstKey(AgencyId agency) {
        try {
            return alwaysNew.execute(status -> {
                if (keys.existsByDestroyedAtIsNotNull()) {
                    throw new AgencyKeysDestroyedException();
                }
                Optional<AgencyEncryptionKey> raced = keys.findFirstByRetiredAtIsNullAndDestroyedAtIsNull();
                if (raced.isPresent()) {
                    return unwrap(agency, raced.get());
                }
                return insertFirstKey(agency);
            });
        } catch (DataIntegrityViolationException e) {
            if (!isCreationRace(e)) {
                throw e;
            }
            // Une autre transaction a créé la clé entre-temps : on la relit (elle est validée).
            return joinOrOpen.execute(status -> keys.findFirstByRetiredAtIsNullAndDestroyedAtIsNull()
                    .map(row -> unwrap(agency, row)).orElseThrow(() -> e));
        }
    }

    private DataKey insertFirstKey(AgencyId agency) {
        int keyVersion = 1;
        int masterVersion = masterKeys.currentVersion();
        try {
            KeysetHandle handle = KeysetHandle.generateNew(StreamingFormat.PARAMETERS, RegistryConfiguration.get());
            byte[] wrapped = TinkProtoKeysetFormat.serializeEncryptedKeyset(handle, masterKeys.aead(masterVersion),
                    wrapAssociatedData(agency, keyVersion, masterVersion), RegistryConfiguration.get());
            keys.saveAndFlush(AgencyEncryptionKey.active(keyVersion, wrapped, masterVersion));
            return new DataKey(keyVersion, handle.getPrimitive(RegistryConfiguration.get(), StreamingAead.class));
        } catch (GeneralSecurityException e) {
            throw new CryptoFailureException("Creation de la cle de donnees de l'agence impossible", e);
        }
    }

    private DataKey unwrap(AgencyId agency, AgencyEncryptionKey row) {
        byte[] wrapped = row.wrappedKey();
        if (row.isDestroyed() || wrapped == null) {
            throw new AgencyKeysDestroyedException();
        }
        try {
            Aead masterAead = masterKeys.aead(row.getMasterKeyVersion());
            KeysetHandle handle = TinkProtoKeysetFormat.parseEncryptedKeyset(wrapped, masterAead,
                    wrapAssociatedData(agency, row.getKeyVersion(), row.getMasterKeyVersion()),
                    RegistryConfiguration.get());
            return new DataKey(row.getKeyVersion(), handle.getPrimitive(RegistryConfiguration.get(),
                    StreamingAead.class));
        } catch (GeneralSecurityException e) {
            // Cause chainée : GeneralSecurityException ne contient ni clé ni contenu
            throw new CryptoFailureException("Cle de donnees de l'agence illisible : la cle maitre configuree "
                    + "(AGENCYSUITE_MASTER_KEY) ne correspond pas a celle qui l'a chiffree", e);
        }
    }

    private static byte[] wrapAssociatedData(AgencyId agency, int keyVersion, int masterKeyVersion) {
        return ("agencysuite-wrap-v1\n" + agency + "\n" + keyVersion + "\n" + masterKeyVersion)
                .getBytes(StandardCharsets.UTF_8);
    }

    private static boolean isCreationRace(DataIntegrityViolationException error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof ConstraintViolationException violation) {
                String name = violation.getConstraintName();
                return name != null && CREATION_RACE_CONSTRAINTS.contains(name.toLowerCase(Locale.ROOT));
            }
        }
        return false;
    }
}
