package ma.agencysuite.shared.crypto;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Random;
import java.util.function.Supplier;
import ma.agencysuite.shared.tenant.AgencyId;
import ma.agencysuite.shared.tenant.TenantContext;

/** Aides des tests de chiffrement : ouvrir un perimetre malgre les exceptions verifiees, chiffrer, dechiffrer. */
final class CryptoTestSupport {

    /** Travail qui peut lever une exception verifiee. */
    @FunctionalInterface
    interface Work<T> {
        T run() throws Exception;
    }

    private static final class Tunnel extends RuntimeException {
        Tunnel(Exception cause) {
            super(cause);
        }
    }

    private CryptoTestSupport() {
    }

    /** Execute dans le perimetre de l'agence ; l'exception verifiee eventuelle est relancee telle quelle. */
    static <T> T inAgency(AgencyId agency, Work<T> work) throws Exception {
        Supplier<T> supplier = () -> {
            try {
                return work.run();
            } catch (RuntimeException e) {
                throw e;
            } catch (Exception e) {
                throw new Tunnel(e);
            }
        };
        try {
            return TenantContext.callAsAgency(agency, supplier);
        } catch (Tunnel e) {
            throw (Exception) e.getCause();
        }
    }

    static byte[] encrypt(AgencyCipher cipher, AgencyId agency, String key, byte[] plaintext) throws Exception {
        return inAgency(agency, () -> {
            ByteArrayOutputStream stored = new ByteArrayOutputStream();
            try (OutputStream out = cipher.encryptingStream(agency, key, stored)) {
                out.write(plaintext);
            }
            return stored.toByteArray();
        });
    }

    static byte[] decrypt(AgencyCipher cipher, AgencyId agency, String key, byte[] stored) throws Exception {
        return inAgency(agency, () -> {
            try (InputStream in = cipher.decryptingStream(agency, key, new java.io.ByteArrayInputStream(stored))) {
                return in.readAllBytes();
            }
        });
    }

    /**
     * Lit en blocs de 64 Kio jusqu'a la fin ou jusqu'a l'echec ; renvoie les octets livres avant l'echec
     * et l'erreur (nulle si tout a ete lu).
     */
    record PartialRead(byte[] delivered, Exception failure) {
    }

    static PartialRead readUntilFailure(AgencyCipher cipher, AgencyId agency, String key, byte[] stored)
            throws Exception {
        return inAgency(agency, () -> {
            ByteArrayOutputStream delivered = new ByteArrayOutputStream();
            try (InputStream in = cipher.decryptingStream(agency, key, new java.io.ByteArrayInputStream(stored))) {
                byte[] buffer = new byte[64 * 1024];
                int n;
                while ((n = in.read(buffer)) > 0) {
                    delivered.write(buffer, 0, n);
                }
                return new PartialRead(delivered.toByteArray(), null);
            } catch (java.io.IOException | RuntimeException e) {
                return new PartialRead(delivered.toByteArray(), e);
            }
        });
    }

    static byte[] randomBytes(int length, long seed) {
        byte[] bytes = new byte[length];
        new Random(seed).nextBytes(bytes);
        return bytes;
    }

    static boolean contains(byte[] haystack, byte[] needle) {
        outer:
        for (int i = 0; i <= haystack.length - needle.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (haystack[i + j] != needle[j]) {
                    continue outer;
                }
            }
            return true;
        }
        return false;
    }
}
