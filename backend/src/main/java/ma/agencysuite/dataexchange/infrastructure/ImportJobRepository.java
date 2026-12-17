package ma.agencysuite.dataexchange.infrastructure;

import java.util.UUID;
import ma.agencysuite.dataexchange.domain.ImportJob;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ImportJobRepository extends JpaRepository<ImportJob, UUID> {
}
