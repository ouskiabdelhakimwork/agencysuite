package ma.agencysuite.files;

import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.UUID;
import ma.agencysuite.shared.tenant.TenantContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Lecture et petits reglages de la base pour les tests du module Fichiers, en SQL direct dans le perimetre plateforme
 * (la RLS y laisse tout voir) : les tests verifient ce qui est reellement en base. Tests uniquement.
 */
@Component
public class FilesTestData {

    /** Ligne de la file de taches pour un fichier. */
    public record TaskRow(String status, int attempts, int maxAttempts, String lastErrorCode) {
    }

    private final TransactionTemplate transaction;
    private final EntityManager entityManager;

    FilesTestData(TransactionTemplate transaction, EntityManager entityManager) {
        this.transaction = transaction;
        this.entityManager = entityManager;
    }

    /** Espace utilise enregistre pour l'agence ; 0 si elle n'a jamais rien depose. */
    public long usedBytes(UUID agencyId) {
        return scalar("SELECT coalesce(sum(used_bytes), 0) FROM file_storage_usage WHERE agency_id = :a", agencyId);
    }

    public long countFiles(UUID agencyId) {
        return scalar("SELECT count(*) FROM stored_file WHERE agency_id = :a", agencyId);
    }

    public long countFolders(UUID agencyId) {
        return scalar("SELECT count(*) FROM folder WHERE agency_id = :a", agencyId);
    }

    public long countFilesWithStatus(UUID agencyId, String status) {
        return TenantContext.callAsPlatform(() -> transaction.execute(s -> ((Number) entityManager
                .createNativeQuery("SELECT count(*) FROM stored_file WHERE agency_id = :a AND status = :s")
                .setParameter("a", agencyId).setParameter("s", status).getSingleResult()).longValue()));
    }

    /** Cle d'objet du fichier (jamais exposee par l'API). */
    public String storageKey(UUID fileId) {
        return TenantContext.callAsPlatform(() -> transaction.execute(s -> (String) entityManager
                .createNativeQuery("SELECT storage_key FROM stored_file WHERE id = :id")
                .setParameter("id", fileId).getSingleResult()));
    }

    /** Taches {@code FILE_SCAN} du fichier, de la plus ancienne a la plus recente. */
    @SuppressWarnings("unchecked")
    public List<TaskRow> scanTasks(UUID fileId) {
        return TenantContext.callAsPlatform(() -> transaction.execute(s -> ((List<Object[]>) entityManager
                .createNativeQuery("SELECT status, attempts, max_attempts, last_error_code FROM background_task "
                        + "WHERE type = 'FILE_SCAN' AND payload ->> 'fileId' = :id ORDER BY created_at, id")
                .setParameter("id", fileId.toString()).getResultList()).stream()
                .map(r -> new TaskRow((String) r[0], ((Number) r[1]).intValue(), ((Number) r[2]).intValue(),
                        (String) r[3]))
                .toList()));
    }

    /** Rend prete maintenant toute tache en attente de l'agence (saute le delai de reprise), sans toucher a l'horloge. */
    public void makeTasksReady(UUID agencyId) {
        TenantContext.runAsPlatform(() -> transaction.executeWithoutResult(s -> entityManager
                .createNativeQuery("UPDATE background_task SET run_after = now() - interval '5 seconds' "
                        + "WHERE agency_id = :a AND status = 'PENDING'")
                .setParameter("a", agencyId).executeUpdate()));
    }

    /** Supprime la fiche d'un fichier (comme le ferait le nettoyage ou la purge du lot 2b), sans toucher au compteur. */
    public void deleteFileRow(UUID fileId) {
        TenantContext.runAsPlatform(() -> transaction.executeWithoutResult(s -> entityManager
                .createNativeQuery("DELETE FROM stored_file WHERE id = :id")
                .setParameter("id", fileId).executeUpdate()));
    }

    private long scalar(String sql, UUID agencyId) {
        return TenantContext.callAsPlatform(() -> transaction.execute(s -> ((Number) entityManager
                .createNativeQuery(sql).setParameter("a", agencyId).getSingleResult()).longValue()));
    }
}
