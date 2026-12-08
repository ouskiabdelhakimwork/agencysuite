package ma.agencysuite.shared.crypto;

import com.google.crypto.tink.aead.AeadConfig;
import com.google.crypto.tink.streamingaead.StreamingAeadConfig;
import java.security.GeneralSecurityException;

/** Enregistrement des types de clés Tink utilisés (AEAD et Streaming AEAD), une seule fois. */
final class TinkRuntime {

    private static final Object LOCK = new Object();
    private static boolean registered;

    private TinkRuntime() {
    }

    static void ensureRegistered() {
        synchronized (LOCK) {
            if (registered) {
                return;
            }
            try {
                AeadConfig.register();
                StreamingAeadConfig.register();
            } catch (GeneralSecurityException e) {
                throw new IllegalStateException("Initialisation de Tink impossible", e);
            }
            registered = true;
        }
    }
}
