package ma.agencysuite.files.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import ma.agencysuite.files.FakeClamd;
import ma.agencysuite.files.FilesTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.health.actuate.endpoint.StatusAggregator;
import org.springframework.boot.health.contributor.Status;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Sante (etape 6, lot 2b) : ClamAV arrete donne l'etat {@code DEGRADED} au composant {@code clamav} mais laisse
 * {@code /actuator/health} a {@code UP} (HTTP 200), et {@code /actuator/health/readiness} (la sonde de Compose en recette)
 * et {@code liveness} ne dependent ni de ClamAV ni du stockage.
 *
 * <p>Sources de Spring Boot 4.1.2 : {@code SimpleStatusAggregator#getAggregateStatus} ne garde que les etats que l'ordre
 * liste ({@code statuses.stream().filter(this::contains).min(comparator).orElse(Status.UNKNOWN)}) ; {@code
 * SimpleHttpCodeStatusMapper} rend 200 pour tout etat non mappe ({@code mappings.getOrDefault(code, STATUS_OK)}) ;
 * {@code AvailabilityProbesHealthEndpointGroups} ne met que {@code livenessState} / {@code readinessState} dans les
 * groupes des sondes. Documentation : « Health Information » et « Kubernetes Probes » du guide Actuator de 4.1.
 */
@FilesTest
class FilesHealthTest {

    @Autowired
    private MockMvc mvc;

    @BeforeEach
    @AfterEach
    void antivirusBackUp() {
        FakeClamd.clean();
    }

    @Test
    void healthIsUpWithTheAntivirusAndTheStorageUp() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.components.clamav.status").value("UP"))
                .andExpect(jsonPath("$.components.storage.status").value("UP"));
    }

    @Test
    void aStoppedAntivirusIsDegradedButTheGlobalHealthStaysUpWithHttp200() throws Exception {
        FakeClamd.down();

        mvc.perform(get("/actuator/health")).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.components.clamav.status").value("DEGRADED"))
                .andExpect(jsonPath("$.components.storage.status").value("UP"));
    }

    @Test
    void theAntivirusIsUpAgainOnceItAnswers() throws Exception {
        FakeClamd.down();
        mvc.perform(get("/actuator/health")).andExpect(jsonPath("$.components.clamav.status").value("DEGRADED"));
        FakeClamd.clean();

        mvc.perform(get("/actuator/health")).andExpect(jsonPath("$.components.clamav.status").value("UP"));
    }

    @Test
    void theReadinessAndLivenessProbesDoNotDependOnTheAntivirusNorOnTheStorage() throws Exception {
        FakeClamd.down();

        for (String probe : new String[] {"/actuator/health/readiness", "/actuator/health/liveness"}) {
            mvc.perform(get(probe)).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("UP"))
                    .andExpect(jsonPath("$.components.clamav").doesNotExist())
                    .andExpect(jsonPath("$.components.storage").doesNotExist());
        }
    }

    /**
     * La regle d'agregation elle-meme, sans le serveur : un etat que l'ordre ne liste pas est ecarte, un {@code DOWN}
     * (stockage) l'emporte. C'est ce qui rend {@code DEGRADED} inoffensif pour l'etat global, et un stockage coupe
     * visible (503) sur {@code /actuator/health} seulement.
     */
    @Test
    void anUnlistedStatusIsIgnoredByTheAggregatorAndADownStatusWins() {
        StatusAggregator aggregator = StatusAggregator.of(List.of("down", "out-of-service", "up", "unknown"));
        Status degraded = new Status("DEGRADED");

        assertThat(aggregator.getAggregateStatus(Status.UP, degraded)).isEqualTo(Status.UP);
        assertThat(aggregator.getAggregateStatus(degraded, Status.UP, Status.UP)).isEqualTo(Status.UP);
        assertThat(aggregator.getAggregateStatus(Status.UP, Status.DOWN, degraded)).isEqualTo(Status.DOWN);
    }
}
