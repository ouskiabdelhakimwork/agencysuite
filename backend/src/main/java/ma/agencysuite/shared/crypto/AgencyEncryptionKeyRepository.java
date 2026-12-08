package ma.agencysuite.shared.crypto;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Clés de l'agence courante : le filtre {@code @TenantId} d'Hibernate et la Row Level Security
 * limitent toute requête à l'agence du périmètre. Interne à {@code shared.crypto}.
 */
interface AgencyEncryptionKeyRepository extends JpaRepository<AgencyEncryptionKey, UUID> {

    Optional<AgencyEncryptionKey> findFirstByRetiredAtIsNullAndDestroyedAtIsNull();

    Optional<AgencyEncryptionKey> findByKeyVersion(int keyVersion);

    boolean existsByDestroyedAtIsNotNull();
}
