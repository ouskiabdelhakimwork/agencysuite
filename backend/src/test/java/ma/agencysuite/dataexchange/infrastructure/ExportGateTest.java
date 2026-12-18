package ma.agencysuite.dataexchange.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;

/** Reglages de l'export et place d'export unique, sans Spring. */
class ExportGateTest {

    private static ExportGate gate(Duration wait) {
        return new ExportGate(new ExportProperties(10_000, wait, Duration.ofSeconds(10)));
    }

    @Test
    void defaultsAreTenThousandRowsAndTenSeconds() {
        ExportProperties defaults = new ExportProperties(10_000, Duration.ofSeconds(10), Duration.ofSeconds(10));
        assertThat(defaults.maxRows()).isEqualTo(10_000);
        assertThatThrownBy(() -> new ExportProperties(10_001, Duration.ofSeconds(10), Duration.ofSeconds(10)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ExportProperties(0, Duration.ofSeconds(10), Duration.ofSeconds(10)))
                .isInstanceOf(IllegalArgumentException.class);
        // Jamais d'attente sans fin : au plus 10 secondes
        assertThatThrownBy(() -> new ExportProperties(10, Duration.ofSeconds(11), Duration.ofSeconds(10)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aSecondExportWaitsAtMostTheTimeoutThenIsRefused() throws InterruptedException {
        ExportGate gate = gate(Duration.ofMillis(300));
        try (ExportGate.Permit first = gate.tryEnter()) {
            assertThat(first).isNotNull();
            assertThat(gate.isFree()).isFalse();
            long start = System.nanoTime();
            assertThat(gate.tryEnter()).isNull();
            long waitedMillis = (System.nanoTime() - start) / 1_000_000;
            assertThat(waitedMillis).isBetween(250L, 3_000L);
        }
        assertThat(gate.isFree()).isTrue();
    }

    @Test
    void thePlaceIsGivenBackWhateverHappensAndNeverTwice() throws InterruptedException {
        ExportGate gate = gate(Duration.ofMillis(100));
        assertThatThrownBy(() -> {
            try (ExportGate.Permit permit = gate.tryEnter()) {
                assertThat(permit).isNotNull();
                throw new IllegalStateException("echec pendant la construction du classeur");
            }
        }).isInstanceOf(IllegalStateException.class);
        assertThat(gate.isFree()).isTrue();

        ExportGate.Permit permit = gate.tryEnter();
        permit.close();
        permit.close();
        assertThat(gate.isFree()).isTrue();
        // Une seule place, meme apres une double fermeture
        try (ExportGate.Permit first = gate.tryEnter()) {
            assertThat(first).isNotNull();
            assertThat(gate.tryEnter()).isNull();
        }
    }

    @Test
    void aWaitingExportEntersAsSoonAsThePlaceIsFree() throws Exception {
        ExportGate gate = gate(Duration.ofSeconds(5));
        ExportGate.Permit first = gate.tryEnter();
        Thread releaser = Thread.ofVirtual().start(() -> {
            try {
                Thread.sleep(200);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            first.close();
        });
        long start = System.nanoTime();
        try (ExportGate.Permit second = gate.tryEnter()) {
            assertThat(second).isNotNull();
            assertThat((System.nanoTime() - start) / 1_000_000).isLessThan(3_000L);
        }
        releaser.join();
    }
}
