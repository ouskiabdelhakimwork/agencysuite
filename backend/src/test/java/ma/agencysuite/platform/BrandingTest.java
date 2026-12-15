package ma.agencysuite.platform;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import ma.agencysuite.SeaweedFsTestConfiguration;
import ma.agencysuite.TestcontainersConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;

/**
 * Test d'intégration de l'identité visuelle (US-108) : application complète, PostgreSQL et SeaweedFS réels
 * (Testcontainers), appels par MockMvc. La même composition pour toutes les classes, pour que Spring réutilise un seul
 * contexte.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
@SpringBootTest
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, SeaweedFsTestConfiguration.class})
public @interface BrandingTest {
}
