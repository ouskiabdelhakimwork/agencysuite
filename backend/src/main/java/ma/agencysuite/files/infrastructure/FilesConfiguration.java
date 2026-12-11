package ma.agencysuite.files.infrastructure;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Reglages du module Fichiers ({@link FilesProperties}) et planification de sa maintenance. La planification est activee
 * seulement quand {@code agencysuite.files.maintenance-enabled} l'est (par defaut) : elle ne depend pas de l'executeur de
 * taches, qu'une instance peut couper sans couper la maintenance, et que les tests coupent tous les deux.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(FilesProperties.class)
class FilesConfiguration {

    @Configuration(proxyBeanMethods = false)
    @EnableScheduling
    @ConditionalOnProperty(prefix = "agencysuite.files", name = "maintenance-enabled", havingValue = "true",
            matchIfMissing = true)
    static class FilesSchedulingConfiguration {
    }
}
