package ma.agencysuite.shared.crypto;

import static ma.agencysuite.shared.crypto.CryptoTestSupport.inAgency;
import static ma.agencysuite.shared.crypto.CryptoTestSupport.randomBytes;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.UUID;
import ma.agencysuite.SeaweedFsTestConfiguration;
import ma.agencysuite.TestcontainersConfiguration;
import ma.agencysuite.platform.PlatformTestData;
import ma.agencysuite.shared.storage.InvalidObjectKeyException;
import ma.agencysuite.shared.storage.ObjectKeys;
import ma.agencysuite.shared.storage.ObjectNotFoundException;
import ma.agencysuite.shared.storage.ObjectStorage;
import ma.agencysuite.shared.storage.StorageException;
import ma.agencysuite.shared.tenant.AgencyId;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/**
 * Objets chiffres de bout en bout : EncryptedObjectStore -> AgencyCipher -> ObjectStorage -> SeaweedFS
 * reel (avec identite S3) et PostgreSQL reel. L'application demarre avec la verification du compartiment.
 */
@SpringBootTest
@Import({TestcontainersConfiguration.class, SeaweedFsTestConfiguration.class})
class EncryptedObjectStoreTest {

    @Autowired
    private EncryptedObjectStore store;
    @Autowired
    private ObjectStorage rawStorage;
    @Autowired
    private AgencyCipher cipher;
    @Autowired
    private PlatformTestData data;

    private final String suffix = PlatformTestData.randomSuffix();
    private AgencyId agencyA;
    private AgencyId agencyB;

    @BeforeEach
    void createTwoAgencies() {
        agencyA = new AgencyId(data.createAgency("eos-a-" + suffix));
        agencyB = new AgencyId(data.createAgency("eos-b-" + suffix));
    }

    @AfterEach
    void deleteTestData() {
        data.deleteAgenciesWithSuffix(suffix);
    }

    @Test
    void writesAnEncryptedObjectAndReadsItBack() throws Exception {
        String key = ObjectKeys.agencyKey(agencyA, "files/" + UUID.randomUUID());
        byte[] plaintext = randomBytes(2_345_678, 1);

        inAgency(agencyA, () -> {
            store.put(key, new ByteArrayInputStream(plaintext), plaintext.length);
            assertThat(store.exists(key)).isTrue();
            try (InputStream in = store.get(key)) {
                assertThat(in.readAllBytes()).isEqualTo(plaintext);
            }
            return null;
        });

        // Ce que le stockage contient : ni le clair, ni une taille differente de celle annoncee
        byte[] stored = readRaw(agencyA, key);
        assertThat((long) stored.length).isEqualTo(cipher.ciphertextLength(plaintext.length));
        assertThat(CryptoTestSupport.contains(stored, Arrays.copyOfRange(plaintext, 1000, 1016))).isFalse();

        inAgency(agencyA, () -> {
            store.delete(key);
            assertThat(store.exists(key)).isFalse();
            return null;
        });
    }

    @Test
    void emptyAndTinyObjectsRoundTrip() throws Exception {
        for (int size : new int[] {0, 1, 17}) {
            String key = ObjectKeys.agencyKey(agencyA, "tiny-" + size);
            byte[] plaintext = randomBytes(size, size);
            inAgency(agencyA, () -> {
                store.put(key, new ByteArrayInputStream(plaintext), size);
                try (InputStream in = store.get(key)) {
                    assertThat(in.readAllBytes()).isEqualTo(plaintext);
                }
                store.delete(key);
                return null;
            });
        }
    }

    @Test
    void aModifiedStoredObjectFailsToReadAndDeliversNothingUnauthenticated() throws Exception {
        String key = ObjectKeys.agencyKey(agencyA, "tamper-" + UUID.randomUUID());
        byte[] plaintext = randomBytes(500_000, 2);
        inAgency(agencyA, () -> {
            store.put(key, new ByteArrayInputStream(plaintext), plaintext.length);
            return null;
        });
        byte[] stored = readRaw(agencyA, key);
        stored[stored.length / 2] ^= 0x40;
        rawStorage.put(key, new ByteArrayInputStream(stored), stored.length);

        CryptoTestSupport.PartialRead read = inAgency(agencyA, () -> {
            java.io.ByteArrayOutputStream delivered = new java.io.ByteArrayOutputStream();
            try (InputStream in = store.get(key)) {
                in.transferTo(delivered);
                return new CryptoTestSupport.PartialRead(delivered.toByteArray(), null);
            } catch (IOException e) {
                return new CryptoTestSupport.PartialRead(delivered.toByteArray(), e);
            }
        });

        assertThat(read.failure()).isInstanceOf(EncryptedContentException.class);
        assertThat(read.delivered()).isEmpty();
    }

    @Test
    void anObjectCopiedToAnotherKeyOrAgencyDoesNotDecrypt() throws Exception {
        String key = ObjectKeys.agencyKey(agencyA, "original-" + UUID.randomUUID());
        byte[] plaintext = randomBytes(10_000, 3);
        inAgency(agencyA, () -> {
            store.put(key, new ByteArrayInputStream(plaintext), plaintext.length);
            return null;
        });
        byte[] stored = readRaw(agencyA, key);

        // Recopie brute sous une autre cle de la meme agence
        String copy = ObjectKeys.agencyKey(agencyA, "copy-" + UUID.randomUUID());
        rawStorage.put(copy, new ByteArrayInputStream(stored), stored.length);
        assertThatThrownBy(() -> inAgency(agencyA, () -> readAll(copy))).isInstanceOf(EncryptedContentException.class);

        // Recopie brute sous le prefixe d'une autre agence (qui a sa propre cle)
        String foreign = ObjectKeys.agencyKey(agencyB, "stolen-" + UUID.randomUUID());
        inAgency(agencyB, () -> {
            store.put(ObjectKeys.agencyKey(agencyB, "own"), new ByteArrayInputStream(new byte[] {1}), 1);
            return null;
        });
        rawStorage.put(foreign, new ByteArrayInputStream(stored), stored.length);
        assertThatThrownBy(() -> inAgency(agencyB, () -> readAll(foreign))).isInstanceOf(EncryptedContentException.class);
    }

    @Test
    void anAgencyCannotTouchTheKeysOfAnotherAgency() throws Exception {
        String ofB = ObjectKeys.agencyKey(agencyB, "private");
        inAgency(agencyB, () -> {
            store.put(ofB, new ByteArrayInputStream(new byte[] {1, 2, 3}), 3);
            return null;
        });
        ByteArrayInputStream content = new ByteArrayInputStream(new byte[] {9});

        // Perimetre de A, cle de B : refuse pour chaque operation
        assertThatThrownBy(() -> inAgency(agencyA, () -> {
            store.put(ofB, content, 1);
            return null;
        })).isInstanceOf(AgencyScopeViolationException.class);
        assertThatThrownBy(() -> inAgency(agencyA, () -> store.get(ofB))).isInstanceOf(AgencyScopeViolationException.class);
        assertThatThrownBy(() -> inAgency(agencyA, () -> {
            store.delete(ofB);
            return null;
        })).isInstanceOf(AgencyScopeViolationException.class);
        assertThatThrownBy(() -> inAgency(agencyA, () -> store.exists(ofB))).isInstanceOf(AgencyScopeViolationException.class);
        // Sans perimetre d'agence
        assertThatThrownBy(() -> store.exists(ofB)).isInstanceOf(IllegalStateException.class);
        // L'objet de B est intact
        assertThat(inAgency(agencyB, () -> readAll(ofB))).containsExactly(1, 2, 3);
    }

    @Test
    void anInvalidKeyIsRefusedBeforeAnyWork() {
        assertThatThrownBy(() -> inAgency(agencyA, () -> store.get("agencies/../x")))
                .isInstanceOf(InvalidObjectKeyException.class);
    }

    @Test
    void anAbsentObjectIsReportedAsSuch() {
        String key = ObjectKeys.agencyKey(agencyA, "absent-" + UUID.randomUUID());

        assertThatThrownBy(() -> inAgency(agencyA, () -> store.get(key))).isInstanceOf(ObjectNotFoundException.class);
    }

    @Test
    void afterTheKeysAreDestroyedTheStoredObjectIsUnreadable() throws Exception {
        String key = ObjectKeys.agencyKey(agencyA, "doc-" + UUID.randomUUID());
        String ofB = ObjectKeys.agencyKey(agencyB, "doc-" + UUID.randomUUID());
        inAgency(agencyA, () -> {
            store.put(key, new ByteArrayInputStream(new byte[] {1, 2, 3}), 3);
            return null;
        });
        inAgency(agencyB, () -> {
            store.put(ofB, new ByteArrayInputStream(new byte[] {4, 5, 6}), 3);
            return null;
        });

        inAgency(agencyA, () -> {
            cipher.destroyKeys(agencyA);
            return null;
        });

        // L'objet est toujours present dans le stockage, mais illisible pour toujours
        assertThat(rawStorage.exists(key)).isTrue();
        assertThatThrownBy(() -> inAgency(agencyA, () -> store.get(key))).isInstanceOf(AgencyKeysDestroyedException.class);
        assertThat(inAgency(agencyB, () -> readAll(ofB))).containsExactly(4, 5, 6);
    }

    @Test
    void aPlaintextShorterOrLongerThanAnnouncedStoresNothing() throws Exception {
        String shortKey = ObjectKeys.agencyKey(agencyA, "short-" + UUID.randomUUID());
        String longKey = ObjectKeys.agencyKey(agencyA, "long-" + UUID.randomUUID());

        assertThatThrownBy(() -> inAgency(agencyA, () -> {
            store.put(shortKey, new ByteArrayInputStream(new byte[10]), 20);
            return null;
        })).isInstanceOf(StorageException.class);
        assertThatThrownBy(() -> inAgency(agencyA, () -> {
            store.put(longKey, new ByteArrayInputStream(new byte[30]), 20);
            return null;
        })).isInstanceOf(StorageException.class);

        assertThat(rawStorage.exists(shortKey)).isFalse();
        assertThat(rawStorage.exists(longKey)).isFalse();
    }

    /**
     * Un fichier de 25 Mio : aller-retour exact et mesures pour le compte rendu (taille stockee, duree du
     * chiffrement seul, duree de l'envoi et de la lecture de bout en bout). Le clair est genere a la volee et
     * seulement condense : jamais materialise.
     */
    @Test
    void a25MiBFileRoundTripsAndTheOverheadIsMeasured() throws Exception {
        long size = 25L * 1024 * 1024;
        String key = ObjectKeys.agencyKey(agencyA, "big-" + UUID.randomUUID());

        // Chiffrement seul : flux genere -> chiffrement -> poubelle (la cle d'agence est creee avant, pour ne
        // mesurer que le chiffrement)
        inAgency(agencyA, () -> {
            try (OutputStream out = cipher.encryptingStream(agencyA, key, OutputStream.nullOutputStream())) {
                out.write(0);
            }
            return null;
        });
        long start = System.nanoTime();
        long counted = inAgency(agencyA, () -> {
            CountingOutputStream counter = new CountingOutputStream();
            try (OutputStream out = cipher.encryptingStream(agencyA, key, counter)) {
                writePattern(out, size, null);
            }
            return counter.count;
        });
        long encryptMillis = (System.nanoTime() - start) / 1_000_000;

        MessageDigest written = MessageDigest.getInstance("SHA-256");
        long putStart = System.nanoTime();
        inAgency(agencyA, () -> {
            store.put(key, new PatternInputStream(size, written), size);
            return null;
        });
        long putMillis = (System.nanoTime() - putStart) / 1_000_000;

        MessageDigest read = MessageDigest.getInstance("SHA-256");
        long getStart = System.nanoTime();
        long total = inAgency(agencyA, () -> {
            long bytes = 0;
            try (InputStream in = store.get(key)) {
                byte[] buffer = new byte[64 * 1024];
                int n;
                while ((n = in.read(buffer)) > 0) {
                    read.update(buffer, 0, n);
                    bytes += n;
                }
            }
            return bytes;
        });
        long getMillis = (System.nanoTime() - getStart) / 1_000_000;

        assertThat(total).isEqualTo(size);
        assertThat(read.digest()).isEqualTo(written.digest());
        assertThat(counted).isEqualTo(cipher.ciphertextLength(size));
        System.out.printf("MESURE-LOT1A taille_claire=%d taille_chiffree=%d surcout_octets=%d surcout_pourcent=%.4f "
                        + "chiffrement_seul_ms=%d envoi_chiffre_ms=%d lecture_dechiffree_ms=%d%n",
                size, counted, counted - size, 100.0 * (counted - size) / size, encryptMillis, putMillis, getMillis);
        inAgency(agencyA, () -> {
            store.delete(key);
            return null;
        });
    }

    /**
     * La memoire reste bornee : pendant l'envoi, le clair lu d'avance n'excede jamais ce qui a ete consomme
     * par le stockage de plus de ~3 Mio (segment en cours de remplissage + segment chiffre en attente +
     * bloc de lecture), quelle que soit la taille du contenu.
     */
    @Test
    void theEncryptedUploadBuffersAtMostAFewSegments() throws Exception {
        long size = 40L * 1024 * 1024;
        LeadRecordingStorage recording = new LeadRecordingStorage();
        EncryptedObjectStore local = new EncryptedObjectStore(recording, cipher);
        String key = ObjectKeys.agencyKey(agencyA, "lead-" + UUID.randomUUID());
        PatternInputStream plaintext = new PatternInputStream(size, MessageDigest.getInstance("SHA-256"));
        recording.plaintext = plaintext;

        inAgency(agencyA, () -> {
            local.put(key, plaintext, size);
            return null;
        });

        assertThat(recording.consumed).isEqualTo(cipher.ciphertextLength(size));
        assertThat(recording.maxLead).as("clair lu d'avance, en octets").isLessThan(3L * 1024 * 1024);
    }

    // ---- aides

    private byte[] readRaw(AgencyId agency, String key) throws IOException {
        try (InputStream in = rawStorage.get(key)) {
            return in.readAllBytes();
        }
    }

    private byte[] readAll(String key) throws IOException {
        try (InputStream in = store.get(key)) {
            return in.readAllBytes();
        }
    }

    private static void writePattern(OutputStream out, long size, MessageDigest digest) throws IOException {
        PatternInputStream pattern = new PatternInputStream(size, digest == null ? null : digest);
        pattern.transferTo(out);
    }

    private static final class CountingOutputStream extends OutputStream {
        long count;

        @Override
        public void write(int b) {
            count++;
        }

        @Override
        public void write(byte[] b, int off, int len) {
            count += len;
        }
    }

    /**
     * Octets generes a la demande (jamais en memoire) par repetition d'un bloc aleatoire de 1 Mio : le cout
     * de generation est negligeable, les mesures de chiffrement ne mesurent que le chiffrement. Condense si
     * un condense est fourni.
     */
    static final class PatternInputStream extends InputStream {

        private static final byte[] BLOCK = randomBytes(1 << 20, 99);

        private final long size;
        private final MessageDigest digest;
        long position;

        PatternInputStream(long size, MessageDigest digest) {
            this.size = size;
            this.digest = digest;
        }

        @Override
        public int read() {
            byte[] one = new byte[1];
            return read(one, 0, 1) < 0 ? -1 : one[0] & 0xFF;
        }

        @Override
        public int read(byte[] target, int offset, int length) {
            if (position >= size) {
                return -1;
            }
            int n = (int) Math.min(Math.min(length, size - position), BLOCK.length - (position % BLOCK.length));
            System.arraycopy(BLOCK, (int) (position % BLOCK.length), target, offset, n);
            if (digest != null) {
                digest.update(target, offset, n);
            }
            position += n;
            return n;
        }
    }

    /** Stockage qui lit le contenu en continu et note l'avance du clair sur le chiffre consomme. */
    private static final class LeadRecordingStorage implements ObjectStorage {
        PatternInputStream plaintext;
        long consumed;
        long maxLead;

        @Override
        public void put(String key, InputStream content, long contentLength) {
            byte[] buffer = new byte[64 * 1024];
            try {
                int n;
                while ((n = content.read(buffer)) > 0) {
                    consumed += n;
                    // Le chiffre consomme est plus grand que le clair lu de moins de 0,4 % : l'avance est
                    // l'ecart entre le clair lu et le chiffre consomme
                    maxLead = Math.max(maxLead, plaintext.position - consumed);
                }
            } catch (IOException e) {
                throw new StorageException("lecture", e);
            }
        }

        @Override
        public InputStream get(String key) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void delete(String key) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean exists(String key) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean isAvailable() {
            throw new UnsupportedOperationException();
        }
    }
}
