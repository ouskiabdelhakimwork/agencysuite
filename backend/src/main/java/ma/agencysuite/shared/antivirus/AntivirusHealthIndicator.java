package ma.agencysuite.shared.antivirus;

import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.boot.health.contributor.Status;

/**
 * Sante de l'antivirus (etape 6, lot 2b, ADR-12) : {@code UP} si clamd repond a {@code PING}, sinon l'etat
 * <b>{@code DEGRADED}</b>, jamais {@code DOWN}.
 *
 * <p>Pourquoi {@code DEGRADED} : sans antivirus, l'application tourne, les fichiers restent en quarantaine et leur
 * analyse reprend toute seule quand clamd revient (file de taches). Ce n'est pas une panne qui doit retirer
 * l'application du service. {@code DEGRADED} est un etat <b>personnalise, volontairement absent de l'ordre d'agregation</b>
 * ({@code management.endpoint.health.status.order}) : {@code SimpleStatusAggregator#getAggregateStatus} ecarte les
 * etats que l'ordre ne liste pas ({@code statuses.stream().filter(this::contains)...}), et
 * {@code SimpleHttpCodeStatusMapper} rend 200 pour tout etat non mappe. L'etat global et le code HTTP restent donc ceux
 * des autres contributeurs ({@code UP}, 200), alors que le detail du composant dit {@code DEGRADED}. Un test le prouve
 * ({@code ClamavHealthTest}). La sonde {@code readiness} (celle de Compose en recette) n'inclut que
 * {@code readinessState} : elle ne depend pas de ClamAV.
 *
 * <p>Le {@code PING} est borne a {@link #PING_TIMEOUT} : un clamd qui accepte la connexion sans repondre (le delai de
 * lecture d'une analyse est de plus de deux minutes) ne retient pas l'endpoint de sante.
 */
final class AntivirusHealthIndicator implements HealthIndicator {

    /** Etat personnalise : clamd ne repond pas, les fichiers attendent en quarantaine. */
    static final Status DEGRADED = new Status("DEGRADED", "Antivirus indisponible : les fichiers restent en quarantaine");

    static final Duration PING_TIMEOUT = Duration.ofSeconds(3);

    private final VirusScanner scanner;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    AntivirusHealthIndicator(VirusScanner scanner) {
        this.scanner = scanner;
    }

    @Override
    public Health health() {
        return responds() ? Health.up().build() : Health.status(DEGRADED).build();
    }

    /** Arret de l'application : libere les fils des {@code PING} encore en cours. */
    void close() {
        executor.shutdownNow();
    }

    private boolean responds() {
        Future<Boolean> ping = executor.submit(scanner::ping);
        try {
            return ping.get(PING_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            ping.cancel(true);
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            ping.cancel(true);
            return false;
        } catch (ExecutionException | RuntimeException e) {
            return false;
        }
    }
}
