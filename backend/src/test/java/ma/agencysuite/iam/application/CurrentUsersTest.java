package ma.agencysuite.iam.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import ma.agencysuite.iam.infrastructure.UserPermissionRow;
import ma.agencysuite.shared.security.CurrentUser;
import ma.agencysuite.shared.security.PermissionCode;
import org.junit.jupiter.api.Test;

/** Construction unique des permissions, partagee par la requete et par les taches. */
class CurrentUsersTest {

    private final UUID id = UUID.randomUUID();

    @Test
    void permissionsOfAllRolesAreMergedAndUnknownCodesAreNotGranted() {
        CurrentUser user = CurrentUsers.from(List.of(new UserPermissionRow(id, "data.import"),
                new UserPermissionRow(id, "identity.read"), new UserPermissionRow(id, "data.import"),
                new UserPermissionRow(id, "unknown.permission"), new UserPermissionRow(id, null)));

        assertThat(user.userId()).isEqualTo(id);
        assertThat(user.permissions())
                .containsExactlyInAnyOrder(PermissionCode.DATA_IMPORT, PermissionCode.IDENTITY_READ);
    }

    @Test
    void aUserWithoutRoleHasNoPermission() {
        assertThat(CurrentUsers.from(List.of(new UserPermissionRow(id, null))).permissions()).isEmpty();
    }
}
