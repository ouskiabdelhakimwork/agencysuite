package ma.agencysuite.shared.crypto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;
import ma.agencysuite.AgencySuiteApplication;
import ma.agencysuite.SeaweedFs;
import ma.agencysuite.TestcontainersConfiguration;
import ma.agencysuite.platform.PlatformTestData;
import ma.agencysuite.shared.storage.ObjectKeys;
import ma.agencysuite.shared.storage.ObjectStorage;
import ma.agencysuite.shared.storage.StorageException;
import ma.agencysuite.shared.storage.StorageTestAccess;
import ma.agencysuite.shared.tenant.AgencyId;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * La cle maitre, les cles d'acces S3 et les cles de donnees n'apparaissent dans aucun journal (etape 6,
 * lot 1a, 4) : l'application complete demarre (journal ma.agencysuite en DEBUG), chiffre, lit, detruit
 * des cles et subit une erreur de stockage ; toute la sortie console est ensuite examinee.
 */
@ExtendWith(OutputCaptureExtension.class)
class SecretsNotLoggedTest {

    @Test
    void noSecretAppearsInTheLogs(CapturedOutput output) throws Exception {
        byte[] masterBytes = new byte[32];
        new SecureRandom().nextBytes(masterBytes);
        String masterKey = Base64.getEncoder().encodeToString(masterBytes);
        String suffix = PlatformTestData.randomSuffix();

        try (ConfigurableApplicationContext context = new SpringApplicationBuilder(AgencySuiteApplication.class,
                TestcontainersConfiguration.class)
                // Arguments de ligne de commande : ils l'emportent sur la configuration de test (les proprietes par
                // defaut de SpringApplicationBuilder, elles, sont les moins prioritaires)
                .run("--server.port=0", "--spring.main.banner-mode=off", "--logging.level.ma.agencysuite=DEBUG",
                        "--agencysuite.crypto.master-key=" + masterKey,
                        "--agencysuite.storage.endpoint=" + SeaweedFs.endpoint(),
                        "--agencysuite.storage.bucket=" + SeaweedFs.BUCKET,
                        "--agencysuite.storage.access-key=" + SeaweedFs.ACCESS_KEY,
                        "--agencysuite.storage.secret-key=" + SeaweedFs.SECRET_KEY,
                        "--agencysuite.storage.verify-bucket-on-startup=true")) {
            PlatformTestData data = context.getBean(PlatformTestData.class);
            EncryptedObjectStore store = context.getBean(EncryptedObjectStore.class);
            AgencyCipher cipher = context.getBean(AgencyCipher.class);
            AgencyId agency = new AgencyId(data.createAgency("nolog-" + suffix));
            try {
                String key = ObjectKeys.agencyKey(agency, "doc-" + UUID.randomUUID());
                CryptoTestSupport.inAgency(agency, () -> {
                    store.put(key, new ByteArrayInputStream(new byte[] {1, 2, 3}), 3);
                    try (InputStream in = store.get(key)) {
                        in.readAllBytes();
                    }
                    cipher.destroyKeys(agency);
                    return null;
                });
                // Une erreur de stockage (acces refuse) journalisee par l'application
                try (AutoCloseable wrong = (AutoCloseable) StorageTestAccess.s3("another-access-key-777",
                        "another-secret-key-888")) {
                    ObjectStorage unauthorized = (ObjectStorage) wrong;
                    assertThatThrownBy(() -> unauthorized.put(ObjectKeys.agencyKey(agency, "denied"),
                            new ByteArrayInputStream(new byte[1]), 1)).isInstanceOf(StorageException.class);
                }
                assertThat(context.getBean(ObjectStorage.class)).isNotNull();
            } finally {
                data.deleteAgenciesWithSuffix(suffix);
            }
        }

        String logs = output.getAll();
        assertThat(logs).as("la sortie console n'est pas vide").contains("Started");
        assertThat(logs).doesNotContain(masterKey, HexFormat.of().formatHex(masterBytes),
                SeaweedFs.SECRET_KEY, SeaweedFs.ACCESS_KEY, "another-access-key-777", "another-secret-key-888");
    }
}
