package ma.agencysuite.dataexchange.infrastructure;

import java.util.Optional;
import java.util.UUID;
import ma.agencysuite.dataexchange.domain.ImportEntityType;
import ma.agencysuite.dataexchange.domain.ImportMapping;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ImportMappingRepository extends JpaRepository<ImportMapping, UUID> {

    Optional<ImportMapping> findByEntityType(ImportEntityType entityType);
}
