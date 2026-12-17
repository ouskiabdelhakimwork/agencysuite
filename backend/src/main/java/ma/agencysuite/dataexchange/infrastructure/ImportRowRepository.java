package ma.agencysuite.dataexchange.infrastructure;

import java.util.List;
import java.util.UUID;
import ma.agencysuite.dataexchange.domain.ImportRow;
import ma.agencysuite.dataexchange.domain.ImportRowStatus;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Lignes des imports de l'agence courante (filtre @TenantId + RLS). Les mises a jour en masse augmentent la version :
 * une ecriture concurrente d'une ligne echoue au lieu de la retablir.
 */
public interface ImportRowRepository extends JpaRepository<ImportRow, UUID> {

    Page<ImportRow> findByJobId(UUID jobId, Pageable page);

    Page<ImportRow> findByJobIdAndStatus(UUID jobId, ImportRowStatus status, Pageable page);

    List<ImportRow> findByJobIdAndRowNumberIn(UUID jobId, List<Integer> rowNumbers);

    long countByJobIdAndStatus(UUID jobId, ImportRowStatus status);

    /** Lignes encore a importer, dans l'ordre du fichier (meme regle que {@link ImportRow#isToImport}). */
    @Query("""
            select r.id from ImportRow r
            where r.jobId = :jobId and r.createdEntityId is null
              and (r.status in (ImportRowStatus.VALID, ImportRowStatus.WARNING)
                   or (r.status = ImportRowStatus.DUPLICATE and r.force = true))
            order by r.rowNumber
            """)
    List<UUID> findIdsToImport(@Param("jobId") UUID jobId, Limit limit);

    @Modifying(flushAutomatically = true)
    @Query("delete from ImportRow r where r.jobId = :jobId")
    void deleteByJob(@Param("jobId") UUID jobId);

    @Modifying(flushAutomatically = true)
    @Query("update versioned ImportRow r set r.status = ImportRowStatus.SKIPPED "
            + "where r.jobId = :jobId and r.status = ImportRowStatus.DUPLICATE and r.force = false")
    void skipUnforcedDuplicates(@Param("jobId") UUID jobId);

    @Modifying(flushAutomatically = true)
    @Query("update versioned ImportRow r set r.rowValues = null where r.jobId = :jobId")
    void eraseValues(@Param("jobId") UUID jobId);
}
