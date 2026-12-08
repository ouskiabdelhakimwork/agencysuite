package ma.agencysuite.shared.storage;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.PrintWriter;
import java.io.StringWriter;
import ma.agencysuite.SeaweedFs;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/**
 * Configuration du stockage au demarrage (etape 6, lot 1a, 2.2) : le compartiment, cree par
 * l'initialisation de l'environnement, doit exister ; sinon l'application echoue clairement, sans secret.
 */
class StorageConfigurationTest {

    private static final String WRONG_SECRET = "wrong-secret-key-ABCDEF-0123456789";

    private ApplicationContextRunner runner(String... overrides) {
        ApplicationContextRunner base = new ApplicationContextRunner()
                .withUserConfiguration(StorageConfiguration.class)
                .withPropertyValues(
                        "agencysuite.storage.endpoint=" + SeaweedFs.endpoint(),
                        "agencysuite.storage.bucket=" + SeaweedFs.BUCKET,
                        "agencysuite.storage.access-key=" + SeaweedFs.ACCESS_KEY,
                        "agencysuite.storage.secret-key=" + SeaweedFs.SECRET_KEY);
        return overrides.length == 0 ? base : base.withPropertyValues(overrides);
    }

    @Test
    void startsWhenTheBucketExists() {
        runner().run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(ObjectStorage.class);
        });
    }

    @Test
    void failsClearlyWhenTheBucketDoesNotExist() {
        runner("agencysuite.storage.bucket=missing-bucket").run(context -> assertRefused(context.getStartupFailure(),
                "missing-bucket", SeaweedFs.ACCESS_KEY, SeaweedFs.SECRET_KEY));
    }

    @Test
    void failsClearlyWithAWrongKeyWithoutLeakingIt() {
        runner("agencysuite.storage.secret-key=" + WRONG_SECRET).run(context -> assertRefused(
                context.getStartupFailure(), "inaccessible", WRONG_SECRET, SeaweedFs.SECRET_KEY));
    }

    @Test
    void failsClearlyWhenTheStorageIsUnreachable() {
        runner("agencysuite.storage.endpoint=http://127.0.0.1:1", "agencysuite.storage.connect-timeout=1s")
                .run(context -> assertRefused(context.getStartupFailure(), "injoignable", SeaweedFs.ACCESS_KEY,
                        SeaweedFs.SECRET_KEY));
    }

    @Test
    void refusesToStartWithoutCredentials() {
        runner("agencysuite.storage.access-key=", "agencysuite.storage.secret-key=").run(context -> assertRefused(
                context.getStartupFailure(), "STORAGE_S3_ACCESS_KEY", SeaweedFs.SECRET_KEY));
        runner("agencysuite.storage.secret-key=").run(context -> assertRefused(context.getStartupFailure(),
                "STORAGE_S3_SECRET_KEY", SeaweedFs.SECRET_KEY));
    }

    @Test
    void refusesAnInvalidEndpoint() {
        runner("agencysuite.storage.endpoint=pas une adresse").run(context -> assertRefused(
                context.getStartupFailure(), "STORAGE_S3_ENDPOINT", SeaweedFs.SECRET_KEY));
    }

    @Test
    void thePropertiesNeverPrintTheKeys() {
        StorageProperties properties = new StorageProperties("http://x:1", "us-east-1", "b", "AKEY-VALUE",
                "SKEY-VALUE", true, java.time.Duration.ofSeconds(5), java.time.Duration.ofSeconds(60));

        assertThat(properties.toString()).doesNotContain("AKEY-VALUE", "SKEY-VALUE");
    }

    private static void assertRefused(Throwable failure, String expectedMessage, String... secrets) {
        assertThat(failure).as("l'application doit refuser de demarrer").isNotNull();
        StringBuilder messages = new StringBuilder();
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            messages.append(cause.getMessage()).append('\n');
        }
        StringWriter trace = new StringWriter();
        failure.printStackTrace(new PrintWriter(trace));
        assertThat(messages.toString()).contains(expectedMessage);
        for (String secret : secrets) {
            assertThat(messages.toString()).doesNotContain(secret);
            assertThat(trace.toString()).doesNotContain(secret);
        }
    }
}
