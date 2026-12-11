package ma.agencysuite.shared.antivirus;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.InputStream;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.Test;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.Status;

/**
 * Indicateur de sante de l'antivirus : {@code UP} s'il repond, {@code DEGRADED} (jamais {@code DOWN}) s'il ne repond pas,
 * si son {@code PING} echoue ou s'il ne repond pas dans les 3 secondes.
 */
class AntivirusHealthIndicatorTest {

    /** Antivirus de test : {@code ping()} rend ce qu'on veut, leve, ou ne rend jamais. */
    private static final class StubScanner implements VirusScanner {

        private final java.util.function.BooleanSupplier ping;

        StubScanner(java.util.function.BooleanSupplier ping) {
            this.ping = ping;
        }

        @Override
        public ScanResult scan(InputStream content) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean ping() {
            return ping.getAsBoolean();
        }
    }

    @Test
    void anAntivirusThatAnswersIsUp() {
        AntivirusHealthIndicator indicator = new AntivirusHealthIndicator(new StubScanner(() -> true));

        assertThat(indicator.health().getStatus()).isEqualTo(Status.UP);
        indicator.close();
    }

    @Test
    void anAntivirusThatDoesNotAnswerIsDegradedNeverDown() {
        AntivirusHealthIndicator indicator = new AntivirusHealthIndicator(new StubScanner(() -> false));

        Health health = indicator.health();

        assertThat(health.getStatus().getCode()).isEqualTo("DEGRADED");
        assertThat(health.getStatus()).isNotEqualTo(Status.DOWN);
        indicator.close();
    }

    @Test
    void aPingThatThrowsIsDegraded() {
        AntivirusHealthIndicator indicator = new AntivirusHealthIndicator(new StubScanner(() -> {
            throw new IllegalStateException("clamd en erreur");
        }));

        assertThat(indicator.health().getStatus().getCode()).isEqualTo("DEGRADED");
        indicator.close();
    }

    @Test
    void aPingThatNeverReturnsIsDegradedAfterTheBoundedWaitInsteadOfHangingTheEndpoint() throws Exception {
        CountDownLatch never = new CountDownLatch(1);
        AntivirusHealthIndicator indicator = new AntivirusHealthIndicator(new StubScanner(() -> {
            try {
                never.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return true;
        }));
        long start = System.nanoTime();

        Health health = indicator.health();
        Duration elapsed = Duration.ofNanos(System.nanoTime() - start);

        assertThat(health.getStatus().getCode()).isEqualTo("DEGRADED");
        assertThat(elapsed).isGreaterThanOrEqualTo(AntivirusHealthIndicator.PING_TIMEOUT.minusMillis(200))
                .isLessThan(AntivirusHealthIndicator.PING_TIMEOUT.plusSeconds(5));
        never.countDown();
        indicator.close();
    }
}
