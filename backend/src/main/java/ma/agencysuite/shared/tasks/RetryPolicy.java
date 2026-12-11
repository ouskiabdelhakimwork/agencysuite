package ma.agencysuite.shared.tasks;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.random.RandomGenerator;

/**
 * Délai avant la prochaine tentative d'une tâche en échec : croissant, avec une part aléatoire pour que des tâches
 * échouées ensemble (antivirus arrêté un instant) ne repartent pas toutes au même moment.
 *
 * <p>Par défaut : 10 s après le 1<sup>er</sup> échec, 1 min, 5 min, 30 min, puis 2 h (le dernier délai sert pour toutes
 * les tentatives suivantes), chacun augmenté ou diminué de 20 % au plus. L'horloge et le hasard sont injectés : les
 * tests vérifient les délais sans attendre.
 */
final class RetryPolicy {

    static final List<Duration> DEFAULT_DELAYS = List.of(Duration.ofSeconds(10), Duration.ofMinutes(1),
            Duration.ofMinutes(5), Duration.ofMinutes(30), Duration.ofHours(2));
    static final double DEFAULT_JITTER = 0.2;

    private final List<Duration> delays;
    private final double jitter;
    private final RandomGenerator random;

    RetryPolicy(List<Duration> delays, double jitter, RandomGenerator random) {
        if (delays.isEmpty()) {
            throw new IllegalArgumentException("Au moins un delai");
        }
        if (jitter < 0 || jitter >= 1) {
            throw new IllegalArgumentException("La part aleatoire doit etre dans [0 ; 1[");
        }
        this.delays = List.copyOf(delays);
        this.jitter = jitter;
        this.random = Objects.requireNonNull(random, "random");
    }

    static RetryPolicy standard(RandomGenerator random) {
        return new RetryPolicy(DEFAULT_DELAYS, DEFAULT_JITTER, random);
    }

    /**
     * Somme, au pire, des delais d'attente d'une tache enregistree avec {@code maxAttempts} tentatives : un delai apres
     * chacun des {@code maxAttempts - 1} premiers echecs (le dernier echec est definitif, sans delai), chacun avec la part
     * aleatoire au maximum. Avec les delais par defaut et 10 tentatives : 10 h 36 min de delais de base, soit un peu plus
     * de 12 h avec la part aleatoire.
     */
    static Duration longestTotalDelay(List<Duration> delays, double jitter, int maxAttempts) {
        Duration total = Duration.ZERO;
        for (int failed = 1; failed < maxAttempts; failed++) {
            Duration base = delays.get(Math.min(failed, delays.size()) - 1);
            total = total.plusMillis(Math.round(base.toMillis() * (1 + jitter)));
        }
        return total;
    }

    /**
     * Délai à attendre après {@code failedAttempts} échecs (1 pour le premier échec).
     *
     * @throws IllegalArgumentException si {@code failedAttempts} n'est pas positif
     */
    Duration delayAfter(int failedAttempts) {
        if (failedAttempts < 1) {
            throw new IllegalArgumentException("Au moins un echec");
        }
        Duration base = delays.get(Math.min(failedAttempts, delays.size()) - 1);
        // Facteur dans [1 - jitter ; 1 + jitter[
        double factor = 1 + jitter * (2 * random.nextDouble() - 1);
        return Duration.ofMillis(Math.round(base.toMillis() * factor));
    }
}
