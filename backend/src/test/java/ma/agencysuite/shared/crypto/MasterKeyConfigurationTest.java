package ma.agencysuite.shared.crypto;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/**
 * Cle maitre au demarrage (etape 6, lot 1a, 3.1 et 4) : absente ou mal formee, l'application refuse de
 * demarrer avec un message clair, et ni le message ni la trace n'affichent la valeur recue.
 */
class MasterKeyConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(CryptoConfiguration.class);

    @Test
    void startsWithAValid32ByteKey() {
        runner.withPropertyValues("agencysuite.crypto.master-key=" + Base64.getEncoder().encodeToString(new byte[32]))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    MasterKeyProvider provider = context.getBean(MasterKeyProvider.class);
                    assertThat(provider.currentVersion()).isEqualTo(1);
                    assertThat(provider.aead(1)).isNotNull();
                });
    }

    @Test
    void refusesToStartWithoutAKey() {
        runner.run(context -> assertRefused(context.getStartupFailure(), "AGENCYSUITE_MASTER_KEY est absente", null));
        runner.withPropertyValues("agencysuite.crypto.master-key=")
                .run(context -> assertRefused(context.getStartupFailure(), "AGENCYSUITE_MASTER_KEY est absente", null));
        runner.withPropertyValues("agencysuite.crypto.master-key=   ")
                .run(context -> assertRefused(context.getStartupFailure(), "AGENCYSUITE_MASTER_KEY est absente", null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"CeciNestPasDuBase64-Secret-Visible!!", "%%%%", "====="})
    void refusesAMalformedKeyWithoutEchoingIt(String malformed) {
        runner.withPropertyValues("agencysuite.crypto.master-key=" + malformed)
                .run(context -> assertRefused(context.getStartupFailure(), "n'est pas du Base64 valide", malformed));
    }

    @Test
    void refusesAKeyOfTheWrongLengthWithoutEchoingIt() {
        for (int length : new int[] {1, 16, 24, 31, 33, 64}) {
            byte[] bytes = new byte[length];
            java.util.Arrays.fill(bytes, (byte) 'k');
            String encoded = Base64.getEncoder().encodeToString(bytes);
            runner.withPropertyValues("agencysuite.crypto.master-key=" + encoded)
                    .run(context -> assertRefused(context.getStartupFailure(), "doit faire 32 octets", encoded));
        }
    }

    @Test
    void refusesAMasterKeyVersionBelowOne() {
        runner.withPropertyValues("agencysuite.crypto.master-key=" + Base64.getEncoder().encodeToString(new byte[32]),
                "agencysuite.crypto.master-key-version=0")
                .run(context -> assertRefused(context.getStartupFailure(), "version de la cle maitre", null));
    }

    @Test
    void anUnknownMasterKeyVersionIsRefused() {
        runner.withPropertyValues("agencysuite.crypto.master-key=" + Base64.getEncoder().encodeToString(new byte[32]))
                .run(context -> assertThat(org.assertj.core.api.Assertions.catchThrowable(
                        () -> context.getBean(MasterKeyProvider.class).aead(2)))
                        .isInstanceOf(IllegalStateException.class));
    }

    @Test
    void thePropertiesNeverPrintTheKey() {
        String key = Base64.getEncoder().encodeToString(new byte[32]);

        assertThat(new CryptoProperties(key, 1).toString()).doesNotContain(key).contains("<definie>");
        assertThat(new CryptoProperties(null, 1).toString()).contains("<absente>");
    }

    private static void assertRefused(Throwable failure, String expectedMessage, String secret) {
        assertThat(failure).as("l'application doit refuser de demarrer").isNotNull();
        StringBuilder messages = new StringBuilder();
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            messages.append(cause.getMessage()).append('\n');
        }
        assertThat(messages.toString()).contains(expectedMessage);
        if (secret != null) {
            StringWriter trace = new StringWriter();
            failure.printStackTrace(new PrintWriter(trace));
            assertThat(messages.toString()).doesNotContain(secret);
            assertThat(trace.toString()).doesNotContain(secret);
        }
    }
}
