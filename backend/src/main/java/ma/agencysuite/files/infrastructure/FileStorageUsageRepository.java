package ma.agencysuite.files.infrastructure;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import ma.agencysuite.files.domain.FileStorageUsage;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

/** Compteur d'espace de l'agence courante (filtre @TenantId + RLS : au plus une ligne visible). */
public interface FileStorageUsageRepository extends JpaRepository<FileStorageUsage, UUID> {

    /**
     * Ligne de l'agence courante, <b>verrouillee</b> ({@code SELECT ... FOR UPDATE}) jusqu'a la fin de la transaction
     * de l'appelant : les autres depots de l'agence attendent. Vide si l'agence n'a encore rien depose.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from FileStorageUsage u")
    Optional<FileStorageUsage> lockForUpdate();

    /** Ligne de l'agence courante, sans verrou (lecture seule : {@code GET /files/usage}). Vide si rien n'a ete depose. */
    @Query("select u from FileStorageUsage u")
    Optional<FileStorageUsage> current();
}
