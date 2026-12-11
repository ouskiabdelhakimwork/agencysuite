package ma.agencysuite.shared.storage;

import org.springframework.boot.health.contributor.AbstractHealthIndicator;
import org.springframework.boot.health.contributor.Health;

/**
 * Sante du stockage objet (etape 6, lot 2b) : {@code UP} si le compartiment repond, {@code DOWN} sinon. Rien d'autre n'est
 * expose (ni adresse, ni compartiment, ni message d'erreur).
 *
 * <p>Etat global : un stockage indisponible fait passer {@code /actuator/health} a {@code DOWN} (503) : depots et
 * telechargements echouent, c'est une panne a voir. Il n'est <b>pas</b> dans les groupes {@code liveness} et
 * {@code readiness} (Spring Boot n'y inclut que {@code livenessState} et {@code readinessState} : documentation
 * « Kubernetes Probes ») : la sonde de Compose en recette ne retire pas toute l'application pour une panne qui ne touche
 * que les fichiers.
 */
final class StorageHealthIndicator extends AbstractHealthIndicator {

    private final ObjectStorage storage;

    StorageHealthIndicator(ObjectStorage storage) {
        this.storage = storage;
    }

    @Override
    protected void doHealthCheck(Health.Builder builder) {
        if (storage.isAvailable()) {
            builder.up();
        } else {
            builder.down();
        }
    }
}
