package ma.agencysuite.shared.crypto;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Clé maître de l'application, lue au démarrage : une configuration absente ou mal formée la refuse. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(CryptoProperties.class)
class CryptoConfiguration {

    @Bean
    MasterKeyProvider masterKeyProvider(CryptoProperties properties) {
        return new EnvironmentMasterKeyProvider(properties);
    }
}
