package ma.agencysuite.shared.tasks;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;
import java.util.Random;
import java.util.random.RandomGenerator;
import org.junit.jupiter.api.Test;

/** Délais de reprogrammation : croissants, avec une part aléatoire, sans attente réelle (plan, 1.3 et 1.4). */
class RetryPolicyTest {

    /** Hasard fixé : renvoie toujours la même valeur dans [0 ; 1[. */
    private static RandomGenerator fixed(double value) {
        return new RandomGenerator() {
            @Override
            public long nextLong() {
                throw new UnsupportedOperationException();
            }

            @Override
            public double nextDouble() {
                return value;
            }
        };
    }

    @Test
    void delaysGrowTenSecondsOneMinuteFiveMinutesThirtyMinutesTwoHours() {
        RetryPolicy policy = RetryPolicy.standard(fixed(0.5));        // 0,5 : facteur exactement 1

        assertThat(policy.delayAfter(1)).isEqualTo(Duration.ofSeconds(10));
        assertThat(policy.delayAfter(2)).isEqualTo(Duration.ofMinutes(1));
        assertThat(policy.delayAfter(3)).isEqualTo(Duration.ofMinutes(5));
        assertThat(policy.delayAfter(4)).isEqualTo(Duration.ofMinutes(30));
        assertThat(policy.delayAfter(5)).isEqualTo(Duration.ofHours(2));
    }

    @Test
    void theLastDelayServesForEveryLaterAttempt() {
        RetryPolicy policy = RetryPolicy.standard(fixed(0.5));

        assertThat(policy.delayAfter(6)).isEqualTo(Duration.ofHours(2));
        assertThat(policy.delayAfter(50)).isEqualTo(Duration.ofHours(2));
    }

    @Test
    void theRandomPartStaysWithinTwentyPercent() {
        RetryPolicy lowest = RetryPolicy.standard(fixed(0.0));
        RetryPolicy highest = RetryPolicy.standard(fixed(0.999999));

        assertThat(lowest.delayAfter(1)).isEqualTo(Duration.ofSeconds(8));
        assertThat(lowest.delayAfter(4)).isEqualTo(Duration.ofMinutes(24));
        assertThat(highest.delayAfter(1)).isBetween(Duration.ofMillis(11_990), Duration.ofSeconds(12));
        assertThat(highest.delayAfter(5)).isBetween(Duration.ofMinutes(143), Duration.ofMinutes(144));
    }

    @Test
    void withRealRandomnessEveryDelayIsInsideItsBand() {
        RetryPolicy policy = RetryPolicy.standard(new Random(1234));
        List<Duration> bases = RetryPolicy.DEFAULT_DELAYS;

        for (int attempt = 1; attempt <= 5; attempt++) {
            Duration base = bases.get(attempt - 1);
            for (int i = 0; i < 200; i++) {
                assertThat(policy.delayAfter(attempt).toMillis())
                        .isBetween((long) (base.toMillis() * 0.8) - 1, (long) (base.toMillis() * 1.2) + 1);
            }
        }
    }

    @Test
    void theRandomPartMakesDelaysDiffer() {
        RetryPolicy policy = RetryPolicy.standard(new Random(99));

        List<Duration> delays = List.of(policy.delayAfter(3), policy.delayAfter(3), policy.delayAfter(3),
                policy.delayAfter(3));

        assertThat(delays.stream().distinct().count()).isGreaterThan(1);
    }

    @Test
    void refusesInvalidArguments() {
        assertThatThrownBy(() -> RetryPolicy.standard(fixed(0.5)).delayAfter(0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RetryPolicy(List.of(), 0.2, fixed(0.5)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RetryPolicy(List.of(Duration.ofSeconds(1)), 1.0, fixed(0.5)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
