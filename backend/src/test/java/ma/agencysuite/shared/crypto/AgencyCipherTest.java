package ma.agencysuite.shared.crypto;

import static ma.agencysuite.shared.crypto.CryptoTestSupport.contains;
import static ma.agencysuite.shared.crypto.CryptoTestSupport.decrypt;
import static ma.agencysuite.shared.crypto.CryptoTestSupport.encrypt;
import static ma.agencysuite.shared.crypto.CryptoTestSupport.inAgency;
import static ma.agencysuite.shared.crypto.CryptoTestSupport.randomBytes;
import static ma.agencysuite.shared.crypto.CryptoTestSupport.readUntilFailure;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.crypto.tink.KeysetHandle;
import com.google.crypto.tink.RegistryConfiguration;
import com.google.crypto.tink.TinkProtoKeysetFormat;
import com.google.crypto.tink.streamingaead.AesGcmHkdfStreamingKey;
import jakarta.persistence.EntityManager;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Supplier;
import java.util.stream.LongStream;
import java.util.stream.Stream;
import ma.agencysuite.TestcontainersConfiguration;
import ma.agencysuite.iam.AuditTestData;
import ma.agencysuite.platform.PlatformTestData;
import ma.agencysuite.shared.tenant.AgencyId;
import ma.agencysuite.shared.tenant.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Chiffrement des contenus par la cle de l'agence (etape 6, lot 1a, 3 et 4) : aller-retour, contenu non
 * lisible, alteration, troncature, liaison a l'agence et a la cle d'objet, perimetre, crypto-destruction,
 * creation concurrente de la premiere cle. PostgreSQL reel (RLS, index unique partiel).
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class AgencyCipherTest {

    @Autowired
    private AgencyCipher cipher;
    @Autowired
    private AgencyKeyring keyring;
    @Autowired
    private MasterKeyProvider masterKeys;
    @Autowired
    private PlatformTestData data;
    @Autowired
    private AuditTestData audit;
    @Autowired
    private TransactionTemplate transaction;
    @Autowired
    private EntityManager entityManager;

    private final String suffix = PlatformTestData.randomSuffix();
    private AgencyId agencyA;
    private AgencyId agencyB;

    @BeforeEach
    void createTwoAgencies() {
        agencyA = new AgencyId(data.createAgency("cip-a-" + suffix));
        agencyB = new AgencyId(data.createAgency("cip-b-" + suffix));
    }

    @AfterEach
    void deleteTestData() {
        data.deleteAgenciesWithSuffix(suffix);
    }

    // ---- aller-retour

    /** Tailles de clair autour des limites de segment (le premier segment est plus court : en-tete Tink). */
    static Stream<Long> sizes() {
        long first = StreamingFormat.firstSegmentCapacity();
        long next = StreamingFormat.nextSegmentCapacity();
        return LongStream.of(0, 1, 15, 16, 4095, 4096, 65_536, first - 1, first, first + 1, first + next - 1,
                first + next, first + next + 1, first + 2 * next, first + 2 * next + 1, 5L * 1024 * 1024 + 123)
                .boxed();
    }

    @ParameterizedTest(name = "{0} octets")
    @MethodSource("sizes")
    void roundTripsExactlyAndPredictsTheStoredSize(long size) throws Exception {
        byte[] plaintext = randomBytes((int) size, size);
        String key = objectKey(agencyA, "size-" + size);

        byte[] stored = encrypt(cipher, agencyA, key, plaintext);

        assertThat(decrypt(cipher, agencyA, key, stored)).isEqualTo(plaintext);
        // La taille est annoncee au stockage avant l'envoi : la formule doit etre exacte
        assertThat((long) stored.length).isEqualTo(cipher.ciphertextLength(size));
    }

    // ---- contenu non lisible

    @Test
    void storedContentIsNotRecognisablePlaintext() throws Exception {
        byte[] plaintext = "PASSEPORT-AB1234567-CIN-X123456-IBAN-MA64011519000001205000534921|"
                .repeat(40_000).getBytes(StandardCharsets.UTF_8);
        String key = objectKey(agencyA, "readable");

        byte[] stored = encrypt(cipher, agencyA, key, plaintext);

        assertThat(contains(stored, "PASSEPORT".getBytes(StandardCharsets.UTF_8))).isFalse();
        assertThat(contains(stored, "AB1234567".getBytes(StandardCharsets.UTF_8))).isFalse();
        // Aucune fenetre de 12 octets du clair n'apparait telle quelle (probabilite negligeable par hasard)
        for (int offset = 0; offset < 600; offset += 37) {
            assertThat(contains(stored, Arrays.copyOfRange(plaintext, offset, offset + 12)))
                    .as("fenetre au decalage " + offset).isFalse();
        }
        // Chiffrement randomise : le meme clair ne donne pas deux fois le meme contenu
        assertThat(encrypt(cipher, agencyA, key, plaintext)).isNotEqualTo(stored);
    }

    // ---- alteration et troncature

    @Test
    void aModifiedByteFailsDecryptionAndNeverDeliversUnauthenticatedData() throws Exception {
        long first = StreamingFormat.firstSegmentCapacity();
        byte[] plaintext = randomBytes((int) (first + 2 * StreamingFormat.nextSegmentCapacity() + 1000), 7);
        String key = objectKey(agencyA, "tamper");
        byte[] stored = encrypt(cipher, agencyA, key, plaintext);
        int segment = 1 << 20;

        // Octets alteres : version du format, version de cle, en-tete Tink (longueur, sel), 1er segment
        // (debut, milieu, etiquette), 2e segment, dernier segment.
        int[] positions = {0, 2, StreamingFormat.PREFIX_LENGTH, StreamingFormat.PREFIX_LENGTH + 10,
                StreamingFormat.PREFIX_LENGTH + 45, StreamingFormat.PREFIX_LENGTH + segment / 2,
                StreamingFormat.PREFIX_LENGTH + segment - 3, StreamingFormat.PREFIX_LENGTH + segment + 10,
                StreamingFormat.PREFIX_LENGTH + segment + segment / 2, stored.length - 1};
        for (int position : positions) {
            byte[] tampered = stored.clone();
            tampered[position] ^= 0x01;

            CryptoTestSupport.PartialRead read = readUntilFailure(cipher, agencyA, key, tampered);

            assertThat(read.failure()).as("alteration a l'octet " + position).isInstanceOf(IOException.class);
            // Tout ce qui a ete livre est authentique : c'est un debut exact du clair
            assertThat(read.delivered()).as("octets livres, alteration a " + position)
                    .isEqualTo(Arrays.copyOf(plaintext, read.delivered().length));
            if (position < StreamingFormat.PREFIX_LENGTH + segment) {
                // Alteration dans l'en-tete ou le premier segment : rien n'a ete livre
                assertThat(read.delivered()).as("rien de livre pour une alteration a " + position).isEmpty();
            } else {
                // Les segments qui precedent l'alteration sont authentiques et peuvent avoir ete livres
                // (voir l'egalite avec le debut du clair ci-dessus), jamais celui qui la contient
                assertThat(read.delivered().length).isLessThan(plaintext.length);
            }
        }
    }

    @Test
    void aTruncatedOrExtendedContentIsRefused() throws Exception {
        byte[] plaintext = randomBytes(2_500_000, 11);
        String key = objectKey(agencyA, "truncate");
        byte[] stored = encrypt(cipher, agencyA, key, plaintext);
        int firstSegmentEnd = StreamingFormat.PREFIX_LENGTH + (1 << 20);

        // Coupe pile a la fin d'un segment (le piege classique des flux), au milieu d'un segment, juste apres
        // les en-tetes, et contenu vide
        for (int length : new int[] {firstSegmentEnd, firstSegmentEnd + (1 << 20), stored.length - 1,
                firstSegmentEnd + 100, StreamingFormat.PREFIX_LENGTH + 45, StreamingFormat.PREFIX_LENGTH, 3, 0}) {
            byte[] truncated = Arrays.copyOf(stored, length);
            CryptoTestSupport.PartialRead read = readUntilFailure(cipher, agencyA, key, truncated);
            assertThat(read.failure()).as("contenu coupe a " + length + " octets").isInstanceOf(IOException.class);
        }
        // Octets ajoutes a la fin
        byte[] extended = Arrays.copyOf(stored, stored.length + 16);
        assertThat(readUntilFailure(cipher, agencyA, key, extended).failure()).isInstanceOf(IOException.class);
    }

    // ---- liaison a l'agence et a la cle d'objet

    @Test
    void sameContentUnderAnotherObjectKeyDoesNotDecrypt() throws Exception {
        byte[] plaintext = "contenu".getBytes(StandardCharsets.UTF_8);
        byte[] stored = encrypt(cipher, agencyA, objectKey(agencyA, "one"), plaintext);

        assertThat(decrypt(cipher, agencyA, objectKey(agencyA, "one"), stored)).isEqualTo(plaintext);
        assertThatThrownBy(() -> decrypt(cipher, agencyA, objectKey(agencyA, "two"), stored))
                .isInstanceOf(EncryptedContentException.class);
    }

    @Test
    void sameContentUnderAnotherAgencyDoesNotDecrypt() throws Exception {
        byte[] plaintext = "contenu".getBytes(StandardCharsets.UTF_8);
        // Meme chemin relatif, agences differentes : B a sa propre cle (version 1 comme A)
        byte[] storedByA = encrypt(cipher, agencyA, objectKey(agencyA, "same"), plaintext);
        byte[] storedByB = encrypt(cipher, agencyB, objectKey(agencyB, "same"), plaintext);

        // Un objet de A recopie sous le prefixe de B
        assertThatThrownBy(() -> decrypt(cipher, agencyB, objectKey(agencyB, "same"), storedByA))
                .isInstanceOf(EncryptedContentException.class);
        // et l'inverse
        assertThatThrownBy(() -> decrypt(cipher, agencyA, objectKey(agencyA, "same"), storedByB))
                .isInstanceOf(EncryptedContentException.class);
    }

    @Test
    void anAgencyWithoutKeyCannotReadAnotherAgencysContent() throws Exception {
        byte[] stored = encrypt(cipher, agencyA, objectKey(agencyA, "x"), new byte[] {1, 2, 3});

        // B n'a encore aucune cle : version de cle inconnue, et surtout aucune cle n'est creee en lecture
        assertThatThrownBy(() -> decrypt(cipher, agencyB, objectKey(agencyB, "x"), stored))
                .isInstanceOf(EncryptedContentException.class);
        assertThat(keyRows(agencyB)).isEmpty();
    }

    @Test
    void aWrappedKeyCopiedIntoAnotherAgencysRowCannotBeOpened() throws Exception {
        encrypt(cipher, agencyA, objectKey(agencyA, "x"), new byte[] {1});
        encrypt(cipher, agencyB, objectKey(agencyB, "x"), new byte[] {1});
        byte[] wrappedOfA = (byte[]) keyRows(agencyA).get(0)[1];
        asPlatform(() -> entityManager.createNativeQuery(
                "UPDATE agency_encryption_key SET wrapped_key = :k WHERE agency_id = :a")
                .setParameter("k", wrappedOfA).setParameter("a", agencyB.value()).executeUpdate());

        // Les donnees associees de l'enveloppe lient la cle a son agence
        assertThatThrownBy(() -> encrypt(cipher, agencyB, objectKey(agencyB, "y"), new byte[] {1}))
                .isInstanceOf(CryptoFailureException.class);
    }

    // ---- cle enveloppee par la cle maitre

    @Test
    void theDataKeyIsStoredWrappedByTheMasterKeyAndIsAnAes256GcmHkdfStreamingKey() throws Exception {
        encrypt(cipher, agencyA, objectKey(agencyA, "x"), new byte[] {1});

        List<Object[]> rows = keyRows(agencyA);
        assertThat(rows).hasSize(1);
        byte[] wrapped = (byte[]) rows.get(0)[1];
        assertThat(rows.get(0)[0]).isEqualTo(1);                          // key_version
        assertThat(rows.get(0)[2]).isEqualTo(masterKeys.currentVersion()); // master_key_version
        assertThat(rows.get(0)[3]).isNull();                              // destroyed_at

        // Ouverte avec la cle maitre et les donnees associees de l'enveloppe : une cle Streaming AEAD
        // AES-256-GCM-HKDF, segments de 1 Mio
        byte[] aad = ("agencysuite-wrap-v1\n" + agencyA + "\n1\n" + masterKeys.currentVersion())
                .getBytes(StandardCharsets.UTF_8);
        KeysetHandle handle = TinkProtoKeysetFormat.parseEncryptedKeyset(wrapped,
                masterKeys.aead(masterKeys.currentVersion()), aad, RegistryConfiguration.get());
        assertThat(handle.size()).isEqualTo(1);
        assertThat(handle.getPrimary().getKey()).isInstanceOf(AesGcmHkdfStreamingKey.class);
        AesGcmHkdfStreamingKey key = (AesGcmHkdfStreamingKey) handle.getPrimary().getKey();
        assertThat(key.getParameters()).isEqualTo(StreamingFormat.PARAMETERS);
        assertThat(key.getParameters().getKeySizeBytes()).isEqualTo(32);
        assertThat(key.getParameters().getCiphertextSegmentSizeBytes()).isEqualTo(1 << 20);

        // Avec d'autres donnees associees ou une autre cle maitre, elle ne s'ouvre pas
        assertThatThrownBy(() -> TinkProtoKeysetFormat.parseEncryptedKeyset(wrapped,
                masterKeys.aead(masterKeys.currentVersion()), "autre".getBytes(StandardCharsets.UTF_8),
                RegistryConfiguration.get()))
                .isInstanceOf(java.security.GeneralSecurityException.class);
        MasterKeyProvider other = new EnvironmentMasterKeyProvider(new CryptoProperties(
                java.util.Base64.getEncoder().encodeToString(new byte[32]), masterKeys.currentVersion()));
        assertThatThrownBy(() -> TinkProtoKeysetFormat.parseEncryptedKeyset(wrapped,
                other.aead(other.currentVersion()), aad, RegistryConfiguration.get())).isInstanceOf(java.security.GeneralSecurityException.class);
    }

    @Test
    void theKeyIsReusedAcrossCallsAndPerAgency() throws Exception {
        byte[] first = encrypt(cipher, agencyA, objectKey(agencyA, "1"), new byte[] {1});
        byte[] second = encrypt(cipher, agencyA, objectKey(agencyA, "2"), new byte[] {2});
        encrypt(cipher, agencyB, objectKey(agencyB, "1"), new byte[] {1});

        assertThat(keyRows(agencyA)).hasSize(1);
        assertThat(keyRows(agencyB)).hasSize(1);
        // Chaque contenu porte la version de la cle utilisee (octets 1 a 4)
        assertThat(Arrays.copyOfRange(first, 0, 5)).containsExactly(1, 0, 0, 0, 1);
        assertThat(Arrays.copyOfRange(second, 0, 5)).containsExactly(1, 0, 0, 0, 1);
        // Deux agences, deux cles enveloppees differentes
        assertThat((byte[]) keyRows(agencyA).get(0)[1]).isNotEqualTo((byte[]) keyRows(agencyB).get(0)[1]);
    }

    @Test
    void anUnknownKeyVersionOrFormatIsRefused() throws Exception {
        String key = objectKey(agencyA, "x");
        byte[] stored = encrypt(cipher, agencyA, key, new byte[] {1, 2, 3});

        byte[] otherVersion = stored.clone();
        otherVersion[4] = 9;
        byte[] otherFormat = stored.clone();
        otherFormat[0] = 2;

        assertThatThrownBy(() -> decrypt(cipher, agencyA, key, otherVersion))
                .isInstanceOf(EncryptedContentException.class).hasMessageContaining("cle");
        assertThatThrownBy(() -> decrypt(cipher, agencyA, key, otherFormat))
                .isInstanceOf(EncryptedContentException.class).hasMessageContaining("format");
    }

    // ---- perimetre

    @Test
    void aCallForAnotherAgencyThanTheScopeIsRefused() throws Exception {
        String key = objectKey(agencyB, "x");
        byte[] stored = encrypt(cipher, agencyB, key, new byte[] {1, 2, 3});

        // Perimetre de A, agence B demandee
        assertThatThrownBy(() -> inAgency(agencyA, () -> cipher.encryptingStream(agencyB, key,
                new ByteArrayOutputStream()))).isInstanceOf(AgencyScopeViolationException.class);
        assertThatThrownBy(() -> inAgency(agencyA, () -> cipher.decryptingStream(agencyB, key,
                new java.io.ByteArrayInputStream(stored)))).isInstanceOf(AgencyScopeViolationException.class);
        assertThatThrownBy(() -> inAgency(agencyA, () -> {
            cipher.destroyKeys(agencyB);
            return null;
        })).isInstanceOf(AgencyScopeViolationException.class);

        // Le perimetre plateforme n'est pas un perimetre d'agence
        assertThatThrownBy(() -> TenantContext.callAsPlatform(() -> encryptQuietly(agencyB, key)))
                .isInstanceOf(AgencyScopeViolationException.class);
        // Sans perimetre
        assertThatThrownBy(() -> encryptQuietly(agencyB, key)).isInstanceOf(AgencyScopeViolationException.class);
        assertThatThrownBy(() -> cipher.destroyKeys(agencyB)).isInstanceOf(AgencyScopeViolationException.class);

        // Rien n'a ete detruit ni cree pour A
        assertThat(keyRows(agencyA)).isEmpty();
        assertThat(keyRows(agencyB)).hasSize(1);
        assertThat(((Object[]) keyRows(agencyB).get(0))[3]).isNull();
    }

    // ---- crypto-destruction

    @Test
    void destroyingTheKeysMakesTheContentUnreadableAndLeavesOtherAgenciesUntouched() throws Exception {
        String keyA = objectKey(agencyA, "doc");
        String keyB = objectKey(agencyB, "doc");
        byte[] plaintext = randomBytes(300_000, 3);
        byte[] storedA = encrypt(cipher, agencyA, keyA, plaintext);
        byte[] storedB = encrypt(cipher, agencyB, keyB, plaintext);

        inAgency(agencyA, () -> {
            cipher.destroyKeys(agencyA);
            return null;
        });

        assertThatThrownBy(() -> decrypt(cipher, agencyA, keyA, storedA)).isInstanceOf(AgencyKeysDestroyedException.class);
        // Plus aucune cle ne se recree pour l'agence
        assertThatThrownBy(() -> encrypt(cipher, agencyA, keyA, plaintext)).isInstanceOf(AgencyKeysDestroyedException.class);
        assertThat(keyRows(agencyA)).hasSize(1);
        // La cle enveloppee est effacee, la ligne reste datee
        Object[] row = keyRows(agencyA).get(0);
        assertThat(row[1]).isNull();
        assertThat(row[3]).isNotNull();
        // L'autre agence n'est pas touchee
        assertThat(decrypt(cipher, agencyB, keyB, storedB)).isEqualTo(plaintext);
        assertThat(keyRows(agencyB).get(0)[3]).isNull();
    }

    @Test
    void destroyingIsAuditedWithCodesOnlyAndOnlyOnce() throws Exception {
        encrypt(cipher, agencyA, objectKey(agencyA, "x"), new byte[] {1});

        inAgency(agencyA, () -> {
            cipher.destroyKeys(agencyA);
            return null;
        });
        inAgency(agencyA, () -> {
            cipher.destroyKeys(agencyA);   // deja detruit : sans effet, sans nouvelle entree
            return null;
        });

        var entries = audit.entries(agencyA.value()).stream()
                .filter(entry -> entry.action().equals("AGENCY_KEYS_DESTROYED")).toList();
        assertThat(entries).hasSize(1);
        assertThat(entries.get(0).entityType()).isEqualTo("AGENCY_KEY");
        assertThat(entries.get(0).entityId()).isEqualTo(agencyA.toString());
        assertThat(entries.get(0).details()).isEqualToIgnoringWhitespace("{\"keys\": 1}");
        assertThat(entries.get(0).actorType()).isEqualTo("SYSTEM");
        assertThat(audit.entries(agencyB.value())).noneMatch(entry -> entry.action().equals("AGENCY_KEYS_DESTROYED"));
    }

    @Test
    void anAgencyDestroyedBeforeItsFirstKeyNeverGetsOne() throws Exception {
        inAgency(agencyA, () -> {
            cipher.destroyKeys(agencyA);
            return null;
        });

        assertThatThrownBy(() -> encrypt(cipher, agencyA, objectKey(agencyA, "x"), new byte[] {1}))
                .isInstanceOf(AgencyKeysDestroyedException.class);
        assertThat(keyRows(agencyA)).hasSize(1);
        assertThat(keyRows(agencyA).get(0)[3]).isNotNull();
    }

    // ---- concurrence

    @Test
    void concurrentFirstUseCreatesExactlyOneKeyAndEveryoneUsesIt() throws Exception {
        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            for (int round = 0; round < 5; round++) {
                AgencyId agency = new AgencyId(data.createAgency("cip-c" + round + "-" + suffix));
                CyclicBarrier start = new CyclicBarrier(threads);
                List<Future<byte[]>> futures = new ArrayList<>();
                for (int t = 0; t < threads; t++) {
                    String key = objectKey(agency, "concurrent-" + t);
                    futures.add(pool.submit(() -> {
                        start.await();
                        return encrypt(cipher, agency, key, ("contenu " + key).getBytes(StandardCharsets.UTF_8));
                    }));
                }
                List<byte[]> stored = new ArrayList<>();
                for (Future<byte[]> future : futures) {
                    stored.add(future.get());
                }

                // Une seule cle, et tous les contenus se relisent avec elle
                assertThat(keyRows(agency)).as("manche " + round).hasSize(1);
                for (int t = 0; t < threads; t++) {
                    String key = objectKey(agency, "concurrent-" + t);
                    assertThat(new String(decrypt(cipher, agency, key, stored.get(t)), StandardCharsets.UTF_8))
                            .isEqualTo("contenu " + key);
                }
            }
        } finally {
            pool.shutdownNow();
        }
    }

    // ---- aides

    private static String objectKey(AgencyId agency, String name) {
        return "agencies/" + agency + "/" + name;
    }

    private Object encryptQuietly(AgencyId agency, String key) {
        try (OutputStream out = cipher.encryptingStream(agency, key, new ByteArrayOutputStream())) {
            return out;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** key_version, wrapped_key, master_key_version, destroyed_at de l'agence (SQL direct, perimetre plateforme). */
    @SuppressWarnings("unchecked")
    private List<Object[]> keyRows(AgencyId agency) {
        return asPlatform(() -> entityManager.createNativeQuery("""
                SELECT key_version, wrapped_key, master_key_version, destroyed_at
                FROM agency_encryption_key WHERE agency_id = :a ORDER BY key_version
                """).setParameter("a", agency.value()).getResultList());
    }

    private <T> T asPlatform(Supplier<T> work) {
        return TenantContext.callAsPlatform(() -> transaction.execute(status -> work.get()));
    }
}
