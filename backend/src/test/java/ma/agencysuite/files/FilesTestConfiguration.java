package ma.agencysuite.files;

import ma.agencysuite.files.application.TestStorageQuota;
import ma.agencysuite.platform.PlatformApi;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.DynamicPropertyRegistrar;

/**
 * Configuration commune des tests d'integration du module Fichiers : l'antivirus de l'application parle au faux clamd
 * ({@link FakeClamd}) et le quota est remplacable par agence ({@link TestStorageQuota}). Importee par
 * {@link FilesTest}, avec la base PostgreSQL et le SeaweedFS de test.
 */
@TestConfiguration(proxyBeanMethods = false)
public class FilesTestConfiguration {

    @Bean
    DynamicPropertyRegistrar fakeClamdProperties() {
        return registry -> {
            registry.add("agencysuite.antivirus.host", () -> "127.0.0.1");
            registry.add("agencysuite.antivirus.port", FakeClamd::port);
        };
    }

    @Bean
    @Primary
    TestStorageQuota testStorageQuota(PlatformApi platform) {
        return new TestStorageQuota(platform);
    }
}
