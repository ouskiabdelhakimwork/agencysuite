package ma.agencysuite.shared.crypto;

import com.google.crypto.tink.StreamingAead;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Map;
import java.util.Objects;
import ma.agencysuite.shared.audit.AuditableEvent;
import ma.agencysuite.shared.tenant.AgencyId;
import ma.agencysuite.shared.tenant.TenantContext;
import ma.agencysuite.shared.tenant.TenantScope;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Chiffrement des contenus avec la clé de l'agence (ADR-23) : chiffrement authentifié <b>en flux</b>
 * (Google Tink, Streaming AEAD AES-256-GCM-HKDF, segments de 1 Mio). Le déchiffrement ne livre jamais un
 * octet non authentifié : chaque segment n'est livré qu'une fois son étiquette vérifiée.
 *
 * <p><b>Données associées</b> : {@code agence, version de clé, clé d'objet}. Un contenu recopié sous une
 * autre agence ou une autre clé d'objet ne se déchiffre pas. Le contenu stocké commence par la version du
 * format et la version de la clé de l'agence ({@link StreamingFormat}).
 *
 * <p><b>Périmètre</b> : l'agence passée en paramètre doit être celle du périmètre courant
 * ({@link TenantContext}), sinon {@link AgencyScopeViolationException} (y compris en périmètre plateforme
 * ou sans périmètre). Aucune méthode n'ouvre un périmètre.
 */
@Service
public class AgencyCipher {

    /** Action de journal d'audit de la crypto-destruction (valeur de {@code AuditAction}, module iam). */
    static final String AUDIT_KEYS_DESTROYED = "AGENCY_KEYS_DESTROYED";
    static final String AUDIT_ENTITY_TYPE = "AGENCY_KEY";

    private final AgencyKeyring keyring;
    private final ApplicationEventPublisher events;

    AgencyCipher(AgencyKeyring keyring, ApplicationEventPublisher events) {
        TinkRuntime.ensureRegistered();
        this.keyring = keyring;
        this.events = events;
    }

    /**
     * Flux qui chiffre ce qu'on y écrit et l'écrit dans {@code destination}, lié à l'agence et à la clé
     * d'objet. À fermer : la fermeture écrit le dernier segment (sans elle le contenu est tronqué) puis
     * ferme {@code destination}. Crée la clé de l'agence à la première utilisation.
     *
     * @throws AgencyScopeViolationException si l'agence n'est pas celle du périmètre
     * @throws AgencyKeysDestroyedException si les clés de l'agence ont été détruites
     */
    public OutputStream encryptingStream(AgencyId agencyId, String objectKey, OutputStream destination)
            throws IOException {
        requireScope(agencyId);
        Objects.requireNonNull(objectKey, "objectKey");
        Objects.requireNonNull(destination, "destination");
        AgencyKeyring.DataKey key = keyring.activeKey(agencyId);
        destination.write(prefix(key.version()));
        try {
            return key.primitive().newEncryptingStream(destination,
                    associatedData(agencyId, key.version(), objectKey));
        } catch (GeneralSecurityException e) {
            throw new CryptoFailureException("Chiffrement impossible", e);
        }
    }

    /**
     * Flux qui lit un contenu produit par {@link #encryptingStream} et le déchiffre. À fermer (ferme
     * {@code source}). Toute lecture peut échouer avec {@link EncryptedContentException} : contenu
     * altéré, tronqué, ou lié à une autre agence ou clé d'objet.
     *
     * @throws AgencyScopeViolationException si l'agence n'est pas celle du périmètre
     * @throws AgencyKeysDestroyedException si la clé a été détruite (contenu définitivement illisible)
     * @throws EncryptedContentException si l'en-tête est invalide ou la version de clé inconnue
     */
    public InputStream decryptingStream(AgencyId agencyId, String objectKey, InputStream source)
            throws IOException {
        requireScope(agencyId);
        Objects.requireNonNull(objectKey, "objectKey");
        Objects.requireNonNull(source, "source");
        byte[] prefix = source.readNBytes(StreamingFormat.PREFIX_LENGTH);
        if (prefix.length < StreamingFormat.PREFIX_LENGTH) {
            throw new EncryptedContentException("Contenu chiffre tronque ou vide");
        }
        if ((prefix[0] & 0xFF) != StreamingFormat.FORMAT_VERSION) {
            throw new EncryptedContentException("Version de format inconnue");
        }
        int keyVersion = ByteBuffer.wrap(prefix, 1, 4).getInt();
        AgencyKeyring.DataKey key = keyring.key(agencyId, keyVersion);
        StreamingAead primitive = key.primitive();
        SourceFailureTracker tracked = new SourceFailureTracker(source);
        try {
            return new TranslatingInputStream(primitive.newDecryptingStream(tracked,
                    associatedData(agencyId, keyVersion, objectKey)), tracked);
        } catch (GeneralSecurityException e) {
            throw new EncryptedContentException("Contenu chiffre illisible", e);
        } catch (IOException e) {
            throw translate(e, tracked);
        }
    }

    /** Taille exacte du contenu stocké pour un clair de {@code plaintextLength} octets. */
    public long ciphertextLength(long plaintextLength) {
        return StreamingFormat.ciphertextLength(plaintextLength);
    }

    /**
     * <b>Crypto-destruction</b> (ADR-33) : efface les clés de données de l'agence. Ses contenus chiffrés
     * deviennent définitivement illisibles et aucune nouvelle clé ne lui sera créée. Les lignes restent
     * avec {@code destroyed_at}. Sans effet (et sans entrée de journal) si tout est déjà détruit.
     *
     * <p>Méthode interne, aucun endpoint dans ce lot. Journalisée dans {@code audit_log}
     * ({@code AGENCY_KEYS_DESTROYED}, codes seulement) dans la même transaction.
     *
     * @throws AgencyScopeViolationException si l'agence n'est pas celle du périmètre
     */
    @Transactional
    public void destroyKeys(AgencyId agencyId) {
        requireScope(agencyId);
        int result = keyring.destroyAll();
        if (result != 0) {
            events.publishEvent(new AuditableEvent(agencyId, AUDIT_KEYS_DESTROYED, AUDIT_ENTITY_TYPE,
                    agencyId.toString(), Map.of("keys", Math.max(result, 0))));
        }
    }

    /** Refuse toute agence autre que celle du périmètre courant (agence uniquement). */
    static void requireScope(AgencyId agencyId) {
        Objects.requireNonNull(agencyId, "agencyId");
        TenantScope scope = TenantContext.current().orElse(null);
        if (!(scope instanceof TenantScope.Agency agency) || !agency.agencyId().equals(agencyId)) {
            throw new AgencyScopeViolationException();
        }
    }

    private static byte[] prefix(int keyVersion) {
        return ByteBuffer.allocate(StreamingFormat.PREFIX_LENGTH).put((byte) StreamingFormat.FORMAT_VERSION)
                .putInt(keyVersion).array();
    }

    private static byte[] associatedData(AgencyId agency, int keyVersion, String objectKey) {
        return ("agencysuite-object-v1\n" + agency + "\n" + keyVersion + "\n" + objectKey)
                .getBytes(StandardCharsets.UTF_8);
    }

    /**
     * Tink signale un contenu altere, tronque ou lie a un autre contexte par une simple IOException
     * (« No matching key found for the ciphertext in the stream », etiquette invalide...). Si la source
     * elle-meme a echoue (reseau, stockage), l'erreur d'origine est conservee ; sinon c'est un contenu
     * illisible : {@link EncryptedContentException}.
     */
    private static IOException translate(IOException error, SourceFailureTracker source) {
        if (error instanceof EncryptedContentException || source.failed) {
            return error;
        }
        return new EncryptedContentException("Contenu chiffre altere, tronque ou lie a une autre agence ou "
                + "une autre cle d'objet", error);
    }

    /** Memorise qu'une lecture de la source a echoue, pour distinguer panne de stockage et contenu altere. */
    private static final class SourceFailureTracker extends java.io.FilterInputStream {

        boolean failed;

        SourceFailureTracker(InputStream in) {
            super(in);
        }

        @Override
        public int read() throws IOException {
            try {
                return super.read();
            } catch (IOException e) {
                failed = true;
                throw e;
            }
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            try {
                return super.read(b, off, len);
            } catch (IOException e) {
                failed = true;
                throw e;
            }
        }

        @Override
        public long skip(long n) throws IOException {
            try {
                return super.skip(n);
            } catch (IOException e) {
                failed = true;
                throw e;
            }
        }
    }

    /** Traduit l'échec d'authentification de Tink en {@link EncryptedContentException}. */
    private static final class TranslatingInputStream extends java.io.FilterInputStream {

        private final SourceFailureTracker source;

        TranslatingInputStream(InputStream in, SourceFailureTracker source) {
            super(in);
            this.source = source;
        }

        @Override
        public int read() throws IOException {
            try {
                return super.read();
            } catch (IOException e) {
                throw translate(e, source);
            }
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            try {
                return super.read(b, off, len);
            } catch (IOException e) {
                throw translate(e, source);
            }
        }

        @Override
        public long skip(long n) throws IOException {
            try {
                return super.skip(n);
            } catch (IOException e) {
                throw translate(e, source);
            }
        }
    }
}
