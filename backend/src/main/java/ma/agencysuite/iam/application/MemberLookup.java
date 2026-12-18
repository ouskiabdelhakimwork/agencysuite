package ma.agencysuite.iam.application;

import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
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
    public Map<UUID, Member> findListedMembers(Collection<UUID> ids) {
        TenantContext.requireAgency();
        Map<UUID, Member> found = new HashMap<>();
        if (ids.isEmpty()) {
            return found;
        }
        for (UserAccount user : users.findAllById(ids)) {
            if (TeamDirectory.LISTED.contains(user.getStatus())) {
                found.put(user.getId(), new Member(user.getId(), user.getFullName(), user.getEmail()));
            }
        }
        return found;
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
                .map(user -> users.findWithPermissions(user.getExternalIdpId(), EnumSet.of(UserStatus.ACTIVE)))
                .filter(rows -> !rows.isEmpty())
                .map(CurrentUsers::from);
    }
}
