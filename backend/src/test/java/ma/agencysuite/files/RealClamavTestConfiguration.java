package ma.agencysuite.files;

import java.time.Duration;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

/**
 * Branche l'application sur un <b>vrai ClamAV</b> (conteneur jetable Testcontainers, meme image figee que les piles de
 * {@code deploy/}, memes reglages que {@code ClamdContainerTest} du lot 1b). Le conteneur ne demarre que quand un
 * test qui importe cette configuration est execute, et s'arrete a la fin de la JVM. Pas de {@code freshclam} : l'image
 * contient deja les signatures de sa construction, le test ne depend pas d'Internet.
 */
@TestConfiguration(proxyBeanMethods = false)
public class RealClamavTestConfiguration {

    /** Meme version figee que deploy/docker-compose.yml et deploy/recette/compose.yaml (jamais stable ni latest). */
    static final String IMAGE = "clamav/clamav:1.5.5";

    private static GenericContainer<?> clamav;

    private static synchronized GenericContainer<?> container() {
        if (clamav == null) {
            clamav = new GenericContainer<>(DockerImageName.parse(IMAGE))
                    .withEnv("CLAMAV_NO_FRESHCLAMD", "true")
                    .withEnv("CLAMD_CONF_StreamMaxLength", "50M")
                    .withEnv("CLAMD_CONF_AlertExceedsMax", "yes")
                    .withExposedPorts(3310)
                    .waitingFor(Wait.forLogMessage(".*socket found, clamd started.*", 1)
                            .withStartupTimeout(Duration.ofMinutes(5)));
            clamav.start();
            Runtime.getRuntime().addShutdownHook(new Thread(clamav::stop));
        }
        return clamav;
    }

    @Bean
    DynamicPropertyRegistrar realClamavProperties() {
        return registry -> {
            registry.add("agencysuite.antivirus.host", () -> container().getHost());
            registry.add("agencysuite.antivirus.port", () -> container().getMappedPort(3310));
        };
    }
}
