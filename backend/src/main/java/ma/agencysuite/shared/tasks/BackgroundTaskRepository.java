package ma.agencysuite.shared.tasks;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Tâches de l'agence courante : le filtre {@code @TenantId} d'Hibernate et la Row Level Security limitent toute
 * requête à l'agence du périmètre. La prise en charge des tâches de toutes les agences ne passe pas par ici (voir
 * {@code TaskClaimer}). Interne à {@code shared.tasks}.
 */
interface BackgroundTaskRepository extends JpaRepository<BackgroundTask, UUID> {
}
