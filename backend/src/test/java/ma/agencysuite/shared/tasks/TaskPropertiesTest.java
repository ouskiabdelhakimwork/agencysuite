package ma.agencysuite.shared.tasks;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Les réglages que la base refuserait à chaque cycle (bail hors de 1 seconde à 1 heure, conservation de moins d'un
 * jour : fonctions SQL de la migration V13) sont refusés au démarrage, pas à chaque prise en charge.
 */
class TaskPropertiesTest {

    @Test
    void theDefaultsAreAccepted() {
        TaskProperties defaults = properties(Duration.ofMinutes(5), Duration.ofDays(7));

        assertThat(defaults.lease()).isEqualTo(Duration.ofMinutes(5));
        assertThat(defaults.doneRetention()).isEqualTo(Duration.ofDays(7));
    }

    @ParameterizedTest
    @ValueSource(longs = {1_000, 60_000, 3_600_000})
    void aLeaseFromOneSecondToOneHourIsAccepted(long millis) {
        assertThatCode(() -> properties(Duration.ofMillis(millis), Duration.ofDays(7))).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(longs = {0, 1, 999, 3_600_001, 7_200_000, 86_400_000})
    void aLeaseOutsideOneSecondToOneHourIsRefused(long millis) {
        assertThatThrownBy(() -> properties(Duration.ofMillis(millis), Duration.ofDays(7)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(longs = {2, 7, 30})
    void aRetentionOfAtLeastTwoDaysIsAccepted(long days) {
        assertThatCode(() -> properties(Duration.ofMinutes(5), Duration.ofDays(days))).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(longs = {0, 1, 3_600, 86_400, 172_799})
    void aRetentionUnderTwoDaysIsRefused(long seconds) {
        assertThatThrownBy(() -> properties(Duration.ofMinutes(5), Duration.ofSeconds(seconds)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static TaskProperties properties(Duration lease, Duration doneRetention) {
        return new TaskProperties(true, Duration.ofSeconds(2), 4, lease, 5, doneRetention, Duration.ofHours(1),
                Duration.ofSeconds(30));
    }
}
