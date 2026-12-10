package ma.agencysuite.files;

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
 * Test d'integration du module Fichiers : application complete, PostgreSQL et SeaweedFS reels (Testcontainers), faux
 * clamd, appels par MockMvc. La meme composition pour toutes les classes, pour que Spring reutilise un seul contexte.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
@SpringBootTest
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, SeaweedFsTestConfiguration.class, FilesTestConfiguration.class})
public @interface FilesTest {
}
