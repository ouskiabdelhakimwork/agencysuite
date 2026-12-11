package ma.agencysuite.files;

import jakarta.persistence.EntityManager;
import java.time.Duration;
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

    // ---- lot 2b : vieillir des lignes (la fonction SQL V15 refuse une horloge qui s'ecarte de celle de la base : on
    // ----          vieillit les DONNEES, pas l'horloge), lire l'etat reel en base

    /** Fait remonter {@code deleted_at} du fichier de {@code age} (il est alors a la corbeille depuis ce temps). */
    public void backdateDeletedAt(UUID fileId, Duration age) {
        update("UPDATE stored_file SET deleted_at = now() - (:s * interval '1 second') WHERE id = :id", fileId, age);
    }

    /** Fait remonter {@code created_at} du fichier de {@code age}. */
    public void backdateCreatedAt(UUID fileId, Duration age) {
        update("UPDATE stored_file SET created_at = now() - (:s * interval '1 second') WHERE id = :id", fileId, age);
    }

    /** Fait remonter {@code updated_at} du fichier de {@code age} (derniere modification de la fiche). */
    public void backdateUpdatedAt(UUID fileId, Duration age) {
        update("UPDATE stored_file SET updated_at = now() - (:s * interval '1 second') WHERE id = :id", fileId, age);
    }

    private void update(String sql, UUID fileId, Duration age) {
        TenantContext.runAsPlatform(() -> transaction.executeWithoutResult(s -> entityManager.createNativeQuery(sql)
                .setParameter("s", age.toSeconds()).setParameter("id", fileId).executeUpdate()));
    }

    /**
     * Cree une fiche {@code UPLOADING} vieille de {@code age} dans le dossier, avec sa reservation d'espace (comme apres
     * une instance arretee en cours d'envoi), et rend sa cle d'objet : le test y depose (ou non) un contenu.
     */
    public UUID insertAbandonedUpload(UUID agencyId, UUID folderId, long size, Duration age) {
        UUID id = UUID.randomUUID();
        TenantContext.runAsPlatform(() -> transaction.executeWithoutResult(s -> {
            entityManager.createNativeQuery("""
                    INSERT INTO stored_file (id, agency_id, folder_id, name, content_type, size, storage_key, status,
                        sensitive, created_at, updated_at, version)
                    VALUES (:id, :a, :folder, 'envoi-interrompu.pdf', 'application/pdf', :size, :key, 'UPLOADING',
                        false, now() - (:s * interval '1 second'), now() - (:s * interval '1 second'), 0)
                    """).setParameter("id", id).setParameter("a", agencyId).setParameter("folder", folderId)
                    .setParameter("size", size).setParameter("key", "agencies/" + agencyId + "/files/" + id)
                    .setParameter("s", age.toSeconds()).executeUpdate();
            entityManager.createNativeQuery("""
                    INSERT INTO file_storage_usage (id, agency_id, used_bytes, created_at, updated_at, version)
                    VALUES (:uid, :a, :size, now(), now(), 0)
                    ON CONFLICT (agency_id) DO UPDATE SET used_bytes = file_storage_usage.used_bytes + :size
                    """).setParameter("uid", UUID.randomUUID()).setParameter("a", agencyId)
                    .setParameter("size", size).executeUpdate();
        }));
        return id;
    }

    /**
     * Cree une fiche de fichier ({@code PENDING} ou {@code CLEAN}) d'une taille donnee, sans objet en stockage, avec sa
     * part du compteur d'espace. Pour les tests de la fonction SQL de maintenance, qui ne lisent que la base.
     */
    public UUID insertFile(UUID agencyId, UUID folderId, String status, long size) {
        UUID id = UUID.randomUUID();
        String scannedAt = "CLEAN".equals(status) ? "now()" : "NULL";
        TenantContext.runAsPlatform(() -> transaction.executeWithoutResult(s -> {
            entityManager.createNativeQuery("""
                    INSERT INTO stored_file (id, agency_id, folder_id, name, content_type, size, sha256, storage_key,
                        status, scanned_at, sensitive, created_at, updated_at, version)
                    VALUES (:id, :a, :folder, 'fichier-de-test.pdf', 'application/pdf', :size,
                        'abababababababababababababababababababababababababababababababab', :key, :status,
                        """ + scannedAt + """
                    , false, now(), now(), 0)
                    """).setParameter("id", id).setParameter("a", agencyId).setParameter("folder", folderId)
                    .setParameter("size", size).setParameter("key", "agencies/" + agencyId + "/files/" + id)
                    .setParameter("status", status).executeUpdate();
            entityManager.createNativeQuery("""
                    INSERT INTO file_storage_usage (id, agency_id, used_bytes, created_at, updated_at, version)
                    VALUES (:uid, :a, :size, now(), now(), 0)
                    ON CONFLICT (agency_id) DO UPDATE SET used_bytes = file_storage_usage.used_bytes + :size
                    """).setParameter("uid", UUID.randomUUID()).setParameter("a", agencyId)
                    .setParameter("size", size).executeUpdate();
        }));
        return id;
    }

    /** Vrai si la fiche existe encore (toutes agences, perimetre plateforme). */
    public boolean fileExists(UUID fileId) {
        return TenantContext.callAsPlatform(() -> transaction.execute(s -> ((Number) entityManager
                .createNativeQuery("SELECT count(*) FROM stored_file WHERE id = :id")
                .setParameter("id", fileId).getSingleResult()).longValue() > 0));
    }

    /** Statut du fichier en base, ou {@code null} si la fiche n'existe plus. */
    @SuppressWarnings("unchecked")
    public String statusOf(UUID fileId) {
        List<String> rows = TenantContext.callAsPlatform(() -> transaction.execute(s -> (List<String>) entityManager
                .createNativeQuery("SELECT status FROM stored_file WHERE id = :id")
                .setParameter("id", fileId).getResultList()));
        return rows.isEmpty() ? null : rows.get(0);
    }

    /** Dossier du fichier en base. */
    public UUID folderOf(UUID fileId) {
        return TenantContext.callAsPlatform(() -> transaction.execute(s -> (UUID) entityManager
                .createNativeQuery("SELECT folder_id FROM stored_file WHERE id = :id")
                .setParameter("id", fileId).getSingleResult()));
    }

    /** Nom du fichier en base. */
    public String nameOf(UUID fileId) {
        return TenantContext.callAsPlatform(() -> transaction.execute(s -> (String) entityManager
                .createNativeQuery("SELECT name FROM stored_file WHERE id = :id")
                .setParameter("id", fileId).getSingleResult()));
    }

    /** Vrai si le fichier est marque sensible en base. */
    public boolean isSensitive(UUID fileId) {
        return TenantContext.callAsPlatform(() -> transaction.execute(s -> (Boolean) entityManager
                .createNativeQuery("SELECT sensitive FROM stored_file WHERE id = :id")
                .setParameter("id", fileId).getSingleResult()));
    }

    /** Vrai si le dossier est marque sensible en base. */
    public boolean isFolderSensitive(UUID folderId) {
        return TenantContext.callAsPlatform(() -> transaction.execute(s -> (Boolean) entityManager
                .createNativeQuery("SELECT sensitive FROM folder WHERE id = :id")
                .setParameter("id", folderId).getSingleResult()));
    }

    private long scalar(String sql, UUID agencyId) {
        return TenantContext.callAsPlatform(() -> transaction.execute(s -> ((Number) entityManager
                .createNativeQuery(sql).setParameter("a", agencyId).getSingleResult()).longValue()));
    }
}
