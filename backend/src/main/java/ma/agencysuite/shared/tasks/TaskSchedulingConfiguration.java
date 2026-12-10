package ma.agencysuite.shared.tasks;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Active la planification {@code @Scheduled} seulement quand l'exécuteur de tâches est activé. */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(prefix = "agencysuite.tasks", name = "worker-enabled", havingValue = "true",
        matchIfMissing = true)
class TaskSchedulingConfiguration {
}
