package ma.agencysuite.shared.antivirus;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Antivirus de l'application. Le démarrage ne dépend pas de ClamAV (aucune vérification ici) : sans antivirus,
 * l'application tourne et les analyses échouent en {@link AntivirusUnavailableException}, les fichiers restant en
 * quarantaine (ADR-12).
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AntivirusProperties.class)
class AntivirusConfiguration {

    @Bean
    VirusScanner virusScanner(AntivirusProperties properties) {
        return new ClamdScanner(properties);
    }
}
