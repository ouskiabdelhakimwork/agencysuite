package ma.agencysuite.iam.application;

import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import ma.agencysuite.iam.IamApi;
import ma.agencysuite.iam.domain.UserAccount;
import ma.agencysuite.iam.domain.UserStatus;
import ma.agencysuite.iam.infrastructure.UserAccountRepository;
import ma.agencysuite.shared.security.CurrentUser;
import ma.agencysuite.shared.security.PermissionCode;
import ma.agencysuite.shared.tenant.TenantContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** {@link IamApi} : membres de l'agence courante. */
@Service
class MemberLookup implements IamApi {

    private final UserAccountRepository users;

    MemberLookup(UserAccountRepository users) {
        this.users = users;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<UUID> findAssignableMemberByEmail(String email) {
        TenantContext.requireAgency();
        if (email == null || email.isBlank()) {
            return Optional.empty();
        }
        return users.findByEmailIgnoreCaseAndStatusIn(email.strip(), TeamDirectory.LISTED).map(UserAccount::getId);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isAssignableMember(UUID userId) {
        TenantContext.requireAgency();
        return users.findById(userId)
                .map(user -> TeamDirectory.LISTED.contains(user.getStatus()))
                .orElse(false);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isActiveMemberWithPermission(UUID userId, PermissionCode permission) {
        return activeMember(userId).map(user -> user.has(permission)).orElse(false);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<CurrentUser> findActiveMember(UUID userId) {
        return activeMember(userId);
    }

    private Optional<CurrentUser> activeMember(UUID userId) {
        TenantContext.requireAgency();
        return users.findById(userId)
                .filter(UserAccount::isActive)
                .map(user -> {
                    Set<PermissionCode> permissions = EnumSet.noneOf(PermissionCode.class);
                    // Ferme par defaut : une permission inconnue du code n'est pas accordee
                    users.findWithPermissions(user.getExternalIdpId(), EnumSet.of(UserStatus.ACTIVE)).stream()
                            .filter(row -> row.permissionCode() != null)
                            .forEach(row -> PermissionCode.fromCode(row.permissionCode()).ifPresent(permissions::add));
                    return new CurrentUser(user.getId(), permissions);
                });
    }
}
