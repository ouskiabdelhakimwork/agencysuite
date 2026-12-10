package ma.agencysuite;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModule;
import org.springframework.modulith.core.ApplicationModules;
import org.springframework.modulith.docs.Documenter;

/**
 * Verifie les frontieres entre modules (ADR-01) : un module n'utilise que les
 * modules declares dans allowedDependencies de son package-info.java, et jamais
 * les classes internes d'un autre module. Echoue au build en cas de violation.
 */
class ModularityTests {

    private static final ApplicationModules MODULES = ApplicationModules.of(AgencySuiteApplication.class);

    @Test
    void respectsModuleBoundaries() {
        MODULES.verify();
    }

    /**
     * Etape 5, lot 1 : le CRM ne s'appuie que sur le noyau partage, et iam ne connait pas le CRM. Etape 6, lot 2 : crm
     * implemente aussi les gardes d'espace de fichiers du module files (dependance de crm vers files).
     */
    @Test
    void crmDependsOnlyOnSharedAndFilesAndIamDoesNotDependOnCrm() {
        assertThat(directDependencies("crm")).containsExactly("files", "shared");
        assertThat(directDependencies("iam")).doesNotContain("crm");
    }

    /**
     * Etape 5, lot 3 : supplier ne s'appuie que sur le noyau partage (ni crm ni iam), et crm reste
     * limite a shared (et, depuis l'etape 6 lot 2, files) apres le deplacement de SearchKeys.
     */
    @Test
    void supplierDependsOnlyOnSharedAndIamDoesNotDependOnSupplier() {
        assertThat(directDependencies("supplier")).containsExactly("shared");
        assertThat(directDependencies("crm")).containsExactly("files", "shared");
        assertThat(directDependencies("iam")).doesNotContain("supplier");
    }

    /**
     * Etape 6, lot 2 : files ne s'appuie que sur le noyau partage et sur platform (quota du palier). Il ne depend
     * jamais de crm (la dependance va de crm vers files, par l'interface FileWorkspaceGuard), ni de iam (audit par
     * l'evenement generique), et aucun autre module ne depend de files que crm.
     */
    @Test
    void filesDependsOnlyOnSharedAndPlatformAndOnlyCrmDependsOnFiles() {
        assertThat(directDependencies("files")).containsExactly("platform", "shared");
        for (String module : new String[] {"iam", "platform", "supplier"}) {
            assertThat(directDependencies(module)).as(module).doesNotContain("files");
        }
    }

    /**
     * Etape 5, lot 4 : les demandes restent dans crm, limite a shared et files (aucune dependance vers iam
     * pour le responsable) ; l'annuaire de l'equipe est dans iam, qui ne connait toujours pas crm.
     */
    @Test
    void requestsStayInCrmAndTheTeamDirectoryInIam() {
        assertThat(directDependencies("crm")).containsExactly("files", "shared");
        assertThat(directDependencies("iam")).doesNotContain("crm");
        assertThat(MODULES.getModuleByType(ma.agencysuite.crm.application.CustomerRequestRegistry.class))
                .hasValueSatisfying(module -> assertThat(module.getIdentifier().toString()).isEqualTo("crm"));
        assertThat(MODULES.getModuleByType(ma.agencysuite.iam.application.TeamDirectory.class))
                .hasValueSatisfying(module -> assertThat(module.getIdentifier().toString()).isEqualTo("iam"));
    }

    private static java.util.List<String> directDependencies(String moduleName) {
        ApplicationModule module = MODULES.getModuleByName(moduleName).orElseThrow();
        return module.getDirectDependencies(MODULES).uniqueModules()
                .map(dependency -> dependency.getIdentifier().toString())
                .distinct().sorted().toList();
    }

    /** Genere les diagrammes des modules dans target/spring-modulith-docs (PlantUML). */
    @Test
    void writesModuleDocumentation() {
        new Documenter(MODULES).writeDocumentation();
    }
}
