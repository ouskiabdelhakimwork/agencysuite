package ma.agencysuite.dataexchange.infrastructure;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Reglages des imports. {@code retention} : duree apres laquelle le fichier depose et les valeurs lues sont effaces.
 * {@code scanMaxAttempts} : tentatives d'analyse antivirus avant l'echec (10 couvrent environ 11 heures).
 */
@ConfigurationProperties("agencysuite.imports")
public record ImportProperties(
        @DefaultValue("7d") Duration retention,
        @DefaultValue("10") int scanMaxAttempts) {

    public ImportProperties {
        if (retention.compareTo(Duration.ofHours(1)) < 0 || retention.compareTo(Duration.ofDays(30)) > 0) {
            throw new IllegalArgumentException("agencysuite.imports.retention doit etre de 1 heure a 30 jours");
        }
        if (scanMaxAttempts < 1 || scanMaxAttempts > 100) {
            throw new IllegalArgumentException("agencysuite.imports.scan-max-attempts doit etre de 1 a 100");
        }
    }
}
