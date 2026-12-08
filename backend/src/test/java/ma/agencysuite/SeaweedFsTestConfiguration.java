package ma.agencysuite;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;

/**
 * Branche le stockage de l'application sur le SeaweedFS de test ({@link SeaweedFs}), avec identite S3 et
 * verification du compartiment au demarrage. A importer, avec {@link TestcontainersConfiguration}, par les
 * tests qui lisent ou ecrivent des objets : {@code @Import({TestcontainersConfiguration.class,
 * SeaweedFsTestConfiguration.class})}. Les autres tests gardent la configuration sans stockage reel.
 */
@TestConfiguration(proxyBeanMethods = false)
public class SeaweedFsTestConfiguration {

    @Bean
    DynamicPropertyRegistrar seaweedFsProperties() {
        return registry -> {
            registry.add("agencysuite.storage.endpoint", SeaweedFs::endpoint);
            registry.add("agencysuite.storage.bucket", () -> SeaweedFs.BUCKET);
            registry.add("agencysuite.storage.access-key", () -> SeaweedFs.ACCESS_KEY);
            registry.add("agencysuite.storage.secret-key", () -> SeaweedFs.SECRET_KEY);
            registry.add("agencysuite.storage.verify-bucket-on-startup", () -> true);
        };
    }
}
