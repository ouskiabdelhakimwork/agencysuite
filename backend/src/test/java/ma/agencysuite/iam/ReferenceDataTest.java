package ma.agencysuite.iam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import jakarta.persistence.EntityManager;
import java.util.Arrays;
import java.util.List;
import java.util.function.Supplier;
import ma.agencysuite.TestcontainersConfiguration;
import ma.agencysuite.shared.security.PermissionCode;
import ma.agencysuite.shared.tenant.TenantContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Donnees de reference des droits (migration V4) : alignees sur le code, MANAGER a tout, et
 * l'application ne peut pas les modifier (seule une migration le peut).
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class ReferenceDataTest {

    @Autowired
    private TransactionTemplate transaction;
    @Autowired
    private EntityManager entityManager;

    @Test
    void permissionCodeMatchesThePermissionTableExactly() {
        List<String> inDatabase = strings("SELECT code FROM permission ORDER BY code");

        assertThat(inDatabase).containsExactlyInAnyOrderElementsOf(
                Arrays.stream(PermissionCode.values()).map(PermissionCode::code).toList());
    }

    @Test
    void systemRolesAreTheFourDefaultRoles() {
        assertThat(strings("SELECT code FROM system_role"))
                .containsExactlyInAnyOrder("MANAGER", "SALES", "OPERATIONS", "ACCOUNTANT");
    }

    /** Les roles acceptes par l'API (enum SystemRole) sont exactement ceux de la table system_role. */
    @Test
    void systemRoleEnumMatchesTheTable() {
        assertThat(strings("SELECT code FROM system_role")).containsExactlyInAnyOrderElementsOf(
                Arrays.stream(ma.agencysuite.iam.domain.SystemRole.values()).map(Enum::name).toList());
    }

    /** Garde-fou pour les migrations futures : toute nouvelle permission doit etre donnee au gerant. */
    @Test
    void managerHasEveryPermission() {
        List<String> all = strings("SELECT code FROM permission");
        List<String> manager = strings("SELECT permission_code FROM system_role_permission WHERE role_code = 'MANAGER'");

        assertThat(manager).containsExactlyInAnyOrderElementsOf(all);
    }

    @Test
    void ticketingPermissionIsLinkedToTheTicketingModule() {
        assertThat(strings("SELECT module_code FROM permission WHERE code = 'ticketing.write'"))
                .containsExactly("TICKETING");
    }

    /** Etape 5, lot 1 (migration V7) : repartition des permissions crm.write et supplier.write. */
    @Test
    void crmAndSupplierPermissionsAreSplitBetweenRoles() {
        assertThat(rolesWith("crm.write")).containsExactlyInAnyOrder("MANAGER", "SALES", "OPERATIONS");
        assertThat(rolesWith("supplier.write")).containsExactlyInAnyOrder("MANAGER", "OPERATIONS");
        assertThat(strings("SELECT code FROM permission WHERE code IN ('crm.write', 'supplier.write') "
                + "AND module_code IS NULL")).containsExactlyInAnyOrder("crm.write", "supplier.write");
    }

    /**
     * Etape 6, lot 2 (migration V14) : files.manage (supprimer, restaurer et relancer l'analyse des fichiers des
     * autres) est reservee au gerant, et ne depend d'aucun module souscrit (socle).
     */
    @Test
    void filesManageBelongsToTheManagerOnly() {
        assertThat(rolesWith("files.manage")).containsExactly("MANAGER");
        assertThat(strings("SELECT code FROM permission WHERE code = 'files.manage' AND module_code IS NULL"))
                .containsExactly("files.manage");
    }

    /**
     * Etape 6, lot 4 (migration V17) : settings.manage (modifier les couleurs et le logo de l'agence) est reservee au
     * gerant, et ne depend d'aucun module souscrit (socle).
     */
    @Test
    void settingsManageBelongsToTheManagerOnly() {
        assertThat(rolesWith("settings.manage")).containsExactly("MANAGER");
        assertThat(strings("SELECT code FROM permission WHERE code = 'settings.manage' AND module_code IS NULL"))
                .containsExactly("settings.manage");
    }

    /** Etape 7, lot 7a (migration V18) : data.import est reservee au gerant, sans module souscrit. */
    @Test
    void dataImportBelongsToTheManagerOnly() {
        assertThat(rolesWith("data.import")).containsExactly("MANAGER");
        assertThat(strings("SELECT code FROM permission WHERE code = 'data.import' AND module_code IS NULL"))
                .containsExactly("data.import");
    }

    private List<String> rolesWith(String permission) {
        return strings("SELECT role_code FROM system_role_permission WHERE permission_code = '" + permission + "'");
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "INSERT INTO permission (code) VALUES ('pirate.write')",
        "UPDATE permission SET module_code = NULL WHERE code = 'ticketing.write'",
        "DELETE FROM permission WHERE code = 'audit.read'",
        "INSERT INTO system_role (code) VALUES ('PIRATE')",
        "DELETE FROM system_role WHERE code = 'SALES'",
        "INSERT INTO system_role_permission (role_code, permission_code) VALUES ('SALES', 'audit.read')",
        "UPDATE system_role_permission SET role_code = 'SALES' WHERE role_code = 'MANAGER'",
        "DELETE FROM system_role_permission WHERE role_code = 'MANAGER'",
    })
    void applicationRoleCannotWriteReferenceData(String statement) {
        // Meme dans le perimetre plateforme, le role agencysuite_app n'a que SELECT.
        assertThatThrownBy(() -> asPlatform(() -> entityManager.createNativeQuery(statement).executeUpdate()))
                .rootCause()
                .hasMessageContaining("permission denied");
    }

    @SuppressWarnings("unchecked")
    private List<String> strings(String sql) {
        return asPlatform(() -> (List<String>) entityManager.createNativeQuery(sql).getResultList());
    }

    private <T> T asPlatform(Supplier<T> work) {
        return TenantContext.callAsPlatform(() -> transaction.execute(status -> work.get()));
    }
}
