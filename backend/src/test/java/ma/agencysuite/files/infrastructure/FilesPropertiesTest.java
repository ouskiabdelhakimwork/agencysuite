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
    void theMaintenanceDefaultsAreThirtyDaysOneHourAndEveryFifteenMinutes() {
        FilesProperties properties = bind(java.util.Map.of());

        assertThat(properties.trashRetention()).isEqualTo(java.time.Duration.ofDays(30));
        assertThat(properties.uploadAbandonedAfter()).isEqualTo(java.time.Duration.ofHours(1));
        assertThat(properties.scanLostMargin()).isEqualTo(java.time.Duration.ofHours(1));
        assertThat(properties.maintenanceEnabled()).isTrue();
        assertThat(properties.maintenanceInterval()).isEqualTo(java.time.Duration.ofMinutes(15));
        assertThat(properties.maintenanceBatchSize()).isEqualTo(50);
    }

    /** Les bornes suivent celles de la fonction SQL V15 (avec une marge pour la corbeille : au moins 2 jours). */
    @Test
    void theMaintenanceSettingsAreBounded() {
        String[][] refused = {{"trash-retention", "1d"}, {"trash-retention", "366d"}, {"upload-abandoned-after", "9m"},
            {"upload-abandoned-after", "8d"}, {"scan-lost-margin", "9m"}, {"scan-lost-margin", "8d"},
            {"maintenance-interval", "59s"}, {"maintenance-interval", "25h"}, {"maintenance-batch-size", "0"},
            {"maintenance-batch-size", "501"}};
        for (String[] setting : refused) {
            assertThatThrownBy(() -> bind(java.util.Map.of("agencysuite.files." + setting[0], setting[1])))
                    .as(setting[0] + "=" + setting[1]).hasRootCauseInstanceOf(IllegalArgumentException.class);
        }
        String[][] accepted = {{"trash-retention", "2d"}, {"trash-retention", "365d"},
            {"upload-abandoned-after", "10m"}, {"upload-abandoned-after", "7d"}, {"maintenance-interval", "1m"},
            {"maintenance-interval", "24h"}, {"maintenance-batch-size", "1"}, {"maintenance-batch-size", "500"}};
        for (String[] setting : accepted) {
            assertThat(bind(java.util.Map.of("agencysuite.files." + setting[0], setting[1]))).as(setting[0])
                    .isNotNull();
        }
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
