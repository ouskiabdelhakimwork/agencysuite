package ma.agencysuite.shared.crypto;

import com.google.crypto.tink.streamingaead.AesGcmHkdfStreamingParameters;
import com.google.crypto.tink.streamingaead.PredefinedStreamingAeadParameters;

/**
 * Format des contenus chiffrés.
 *
 * <pre>
 *   octet 0      : version du format (1)
 *   octets 1 à 4 : version de la clé de données de l'agence (entier de 32 bits, gros-boutiste)
 *   suite        : flux Tink AES256_GCM_HKDF_1MB (en-tête de 40 octets, puis segments de 1 Mio dont
 *                  chacun porte une étiquette d'authentification de 16 octets ; le dernier segment est
 *                  marqué, donc une troncature est détectée)
 * </pre>
 *
 * <p>Les données associées (authentifiées, non chiffrées) lient le contenu à son agence, à sa clé
 * d'objet et à la version de sa clé : voir {@link AgencyCipher}. Format des segments : documentation Tink,
 * « AES-GCM-HKDF Streaming » (developers.google.com/tink/streaming-aead/aes_gcm_hkdf_streaming).
 */
final class StreamingFormat {

    static final int FORMAT_VERSION = 1;

    /** Version du format (1 octet) + version de clé (4 octets). */
    static final int PREFIX_LENGTH = 5;

    static final AesGcmHkdfStreamingParameters PARAMETERS = PredefinedStreamingAeadParameters.AES256_GCM_HKDF_1MB;

    /** Étiquette d'authentification AES-GCM de chaque segment. */
    private static final int TAG_LENGTH = 16;

    /** Préfixe de nonce tiré au hasard (en-tête Tink : longueur 1 + sel de la taille de la clé dérivée + 7). */
    private static final int NONCE_PREFIX_LENGTH = 7;

    private static final long SEGMENT = PARAMETERS.getCiphertextSegmentSizeBytes();
    private static final long TINK_HEADER = 1L + PARAMETERS.getDerivedAesGcmKeySizeBytes() + NONCE_PREFIX_LENGTH;
    private static final long FIRST_SEGMENT_CAPACITY = SEGMENT - TINK_HEADER - TAG_LENGTH;
    private static final long NEXT_SEGMENT_CAPACITY = SEGMENT - TAG_LENGTH;

    private StreamingFormat() {
    }

    /**
     * Taille exacte du contenu chiffré pour un clair de cette taille : calculée d'après le format
     * documenté (le S3 demande la taille avant l'envoi). Vérifiée contre la sortie réelle de Tink pour les
     * tailles limites par {@code AgencyCipherTest}.
     */
    static long ciphertextLength(long plaintextLength) {
        if (plaintextLength < 0) {
            throw new IllegalArgumentException("Longueur negative");
        }
        long segments = 1;
        if (plaintextLength > FIRST_SEGMENT_CAPACITY) {
            long rest = plaintextLength - FIRST_SEGMENT_CAPACITY;
            segments += (rest + NEXT_SEGMENT_CAPACITY - 1) / NEXT_SEGMENT_CAPACITY;
        }
        return PREFIX_LENGTH + TINK_HEADER + plaintextLength + segments * TAG_LENGTH;
    }

    static long firstSegmentCapacity() {
        return FIRST_SEGMENT_CAPACITY;
    }

    static long nextSegmentCapacity() {
        return NEXT_SEGMENT_CAPACITY;
    }
}
