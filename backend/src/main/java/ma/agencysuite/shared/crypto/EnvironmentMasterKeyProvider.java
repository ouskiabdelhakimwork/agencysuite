package ma.agencysuite.shared.crypto;

import com.google.crypto.tink.Aead;
import com.google.crypto.tink.InsecureSecretKeyAccess;
import com.google.crypto.tink.KeysetHandle;
import com.google.crypto.tink.RegistryConfiguration;
import com.google.crypto.tink.aead.AesGcmKey;
import com.google.crypto.tink.aead.AesGcmParameters;
import com.google.crypto.tink.util.SecretBytes;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.Base64;

/**
 * Clé maître lue dans {@code AGENCYSUITE_MASTER_KEY} (Base64, 32 octets), importée dans Tink sous
 * forme d'une clé AES-256-GCM. Ses octets ne sont conservés nulle part ailleurs que dans l'objet de clé
 * de Tink ; la copie locale est effacée dès l'import.
 *
 * <p>{@code InsecureSecretKeyAccess} est le nom que Tink donne à l'import d'une clé brute : la clé
 * vient ici d'un secret d'environnement, et cet import disparaitra avec le coffre de secrets.
 */
final class EnvironmentMasterKeyProvider implements MasterKeyProvider {

    static final int KEY_SIZE_BYTES = 32;

    private static final String HINT = " Generer une cle : openssl rand -base64 32 (ou, sous PowerShell : "
            + "[Convert]::ToBase64String([Security.Cryptography.RandomNumberGenerator]::GetBytes(32))), puis la "
            + "placer dans AGENCYSUITE_MASTER_KEY (en local : deploy/.env).";

    private final int version;
    private final Aead aead;

    EnvironmentMasterKeyProvider(CryptoProperties properties) {
        TinkRuntime.ensureRegistered();
        if (properties.masterKeyVersion() < 1) {
            throw new MasterKeyConfigurationException(
                    "La version de la cle maitre (agencysuite.crypto.master-key-version) doit etre 1 ou plus.");
        }
        String encoded = properties.masterKey();
        if (encoded == null || encoded.isBlank()) {
            throw new MasterKeyConfigurationException("AGENCYSUITE_MASTER_KEY est absente ou vide : l'application "
                    + "ne demarre pas sans cle maitre." + HINT);
        }
        byte[] raw;
        try {
            raw = Base64.getDecoder().decode(encoded.strip());
        } catch (IllegalArgumentException e) {
            // La cause n'est pas chainee : son message nomme le caractere refuse
            throw new MasterKeyConfigurationException("AGENCYSUITE_MASTER_KEY n'est pas du Base64 valide." + HINT);
        }
        try {
            if (raw.length != KEY_SIZE_BYTES) {
                throw new MasterKeyConfigurationException("AGENCYSUITE_MASTER_KEY doit faire " + KEY_SIZE_BYTES
                        + " octets une fois decodee (44 caracteres en Base64), et non " + raw.length + " octets."
                        + HINT);
            }
            this.aead = aeadFrom(raw);
        } finally {
            Arrays.fill(raw, (byte) 0);
        }
        this.version = properties.masterKeyVersion();
    }

    @Override
    public int currentVersion() {
        return version;
    }

    @Override
    public Aead aead(int requestedVersion) {
        if (requestedVersion != version) {
            throw new IllegalStateException("Version de cle maitre indisponible : " + requestedVersion
                    + " (disponible : " + version + ").");
        }
        return aead;
    }

    private static Aead aeadFrom(byte[] raw) {
        try {
            AesGcmParameters parameters = AesGcmParameters.builder()
                    .setKeySizeBytes(KEY_SIZE_BYTES).setIvSizeBytes(12).setTagSizeBytes(16)
                    .setVariant(AesGcmParameters.Variant.NO_PREFIX).build();
            AesGcmKey key = AesGcmKey.builder().setParameters(parameters)
                    .setKeyBytes(SecretBytes.copyFrom(raw, InsecureSecretKeyAccess.get())).build();
            KeysetHandle handle = KeysetHandle.newBuilder()
                    .addEntry(KeysetHandle.importKey(key).withFixedId(1).makePrimary()).build();
            return handle.getPrimitive(RegistryConfiguration.get(), Aead.class);
        } catch (GeneralSecurityException e) {
            throw new MasterKeyConfigurationException("La cle maitre n'a pas pu etre chargee dans Tink.");
        }
    }
}
