package ma.agencysuite.iam.application;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import ma.agencysuite.iam.infrastructure.UserPermissionRow;
import ma.agencysuite.shared.security.CurrentUser;
import ma.agencysuite.shared.security.PermissionCode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Seule construction d'un {@link CurrentUser} a partir des droits lus en base, pour une requete
 * ({@link CurrentUserResolver}) comme pour une tache ({@link MemberLookup}).
 */
final class CurrentUsers {

    private static final Logger LOG = LoggerFactory.getLogger(CurrentUsers.class);

    private CurrentUsers() {
    }

    /**
     * @param rows lignes d'un seul utilisateur, une par role et permission ; jamais vide
     * @return l'utilisateur avec l'union des permissions de ses roles
     */
    static CurrentUser from(List<UserPermissionRow> rows) {
        Set<PermissionCode> permissions = EnumSet.noneOf(PermissionCode.class);
        for (UserPermissionRow row : rows) {
            if (row.permissionCode() != null) {
                // Ferme par defaut : une permission inconnue du code n'est pas accordee.
                PermissionCode.fromCode(row.permissionCode()).ifPresentOrElse(permissions::add,
                        () -> LOG.warn("Permission inconnue ignoree : {}", row.permissionCode()));
            }
        }
        return new CurrentUser(rows.getFirst().userId(), permissions);
    }
}
