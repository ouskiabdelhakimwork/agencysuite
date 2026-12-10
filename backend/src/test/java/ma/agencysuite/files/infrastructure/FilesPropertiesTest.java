package ma.agencysuite.files.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.util.unit.DataSize;

/** Reglages du module Fichiers : valeurs par defaut (25 Mio, 10 tentatives) et bornes. */
class FilesPropertiesTest {

    private static FilesProperties bind(java.util.Map<String, String> values) {
        return new Binder(new MapConfigurationPropertySource(values)).bindOrCreate("agencysuite.files",
                FilesProperties.class);
    }

    @Test
    void theDefaultsAre25MiBAndTenScanAttempts() {
        FilesProperties properties = bind(java.util.Map.of());

        assertThat(properties.maxFileSize()).isEqualTo(DataSize.ofMegabytes(25));
        assertThat(properties.maxFileSize().toBytes()).isEqualTo(26_214_400L);
        assertThat(properties.scanMaxAttempts()).isEqualTo(10);
    }

    @Test
    void theValuesCanBeSet() {
        FilesProperties properties = bind(java.util.Map.of("agencysuite.files.max-file-size", "1MB",
                "agencysuite.files.scan-max-attempts", "3"));

        assertThat(properties.maxFileSize().toBytes()).isEqualTo(1_048_576L);
        assertThat(properties.scanMaxAttempts()).isEqualTo(3);
    }

    @Test
    void theLimitCannotExceedTheAntivirusStreamLimit() {
        assertThat(bind(java.util.Map.of("agencysuite.files.max-file-size", "50MB")).maxFileSize().toBytes())
                .isEqualTo(50L * 1024 * 1024);
        assertThatThrownBy(() -> bind(java.util.Map.of("agencysuite.files.max-file-size", "51MB")))
                .hasRootCauseInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> bind(java.util.Map.of("agencysuite.files.max-file-size", "0B")))
                .hasRootCauseInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void theNumberOfAttemptsIsBounded() {
        for (String value : new String[] {"0", "-1", "101"}) {
            assertThatThrownBy(() -> bind(java.util.Map.of("agencysuite.files.scan-max-attempts", value)))
                    .hasRootCauseInstanceOf(IllegalArgumentException.class);
        }
        assertThat(bind(java.util.Map.of("agencysuite.files.scan-max-attempts", "100")).scanMaxAttempts())
                .isEqualTo(100);
    }
}
