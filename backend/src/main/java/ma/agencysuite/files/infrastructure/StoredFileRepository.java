package ma.agencysuite.files.infrastructure;

import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import ma.agencysuite.files.FileWorkspaceType;
import ma.agencysuite.files.domain.FileStatus;
import ma.agencysuite.files.domain.StoredFile;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.query.Param;

/** Fichiers de l'agence courante (filtre @TenantId + RLS). */
public interface StoredFileRepository extends JpaRepository<StoredFile, UUID> {

    /**
     * Fichiers d'un dossier hors corbeille et sans les envois en cours ({@code excluded} : {@code UPLOADING}), dans
     * l'ordre du {@code Pageable}.
     */
    Page<StoredFile> findByFolderIdAndDeletedAtIsNullAndStatusNot(UUID folderId, FileStatus excluded,
            Pageable pageable);

    /** Nombre de fichiers hors corbeille d'un dossier, envois en cours compris (un dossier non vide ne se supprime pas). */
    long countByFolderIdAndDeletedAtIsNull(UUID folderId);

    /** Fichiers de la corbeille rattaches a un dossier (a rattacher ailleurs quand le dossier est supprime). */
    List<StoredFile> findByFolderIdAndDeletedAtIsNotNull(UUID folderId);

    /** Tous les fichiers de ces dossiers, corbeille comprise (sensibilite heritee d'un dossier deplace). */
    List<StoredFile> findByFolderIdIn(Collection<UUID> folderIds);

    /** Noms des fichiers hors corbeille d'un dossier, sauf {@code excluded} : sert a eviter un doublon a la restauration. */
    @Query("select f.name from StoredFile f where f.folderId = :folderId and f.deletedAt is null and f.id <> :excluded")
    List<String> findLiveNames(@Param("folderId") UUID folderId, @Param("excluded") UUID excluded);

    // ---- corbeille d'un espace (client, voyageur)

    /**
     * Fichiers de la corbeille d'un espace client ou voyageur, les plus recemment supprimes d'abord ; sans les fichiers
     * sensibles si {@code includeSensitive} est faux. Les envois en cours ne sont jamais a la corbeille.
     */
    @Query("""
            select f from StoredFile f
            where f.deletedAt is not null
              and (:includeSensitive = true or f.sensitive = false)
              and f.folderId in (select d.id from Folder d where d.workspaceType = :type and d.workspaceId = :workspaceId)
            order by f.deletedAt desc, f.id
            """)
    Page<StoredFile> findTrash(@Param("type") FileWorkspaceType type, @Param("workspaceId") UUID workspaceId,
            @Param("includeSensitive") boolean includeSensitive, Pageable pageable);

    /** Comme {@link #findTrash} pour l'espace interne de l'agence (pas d'identifiant d'espace). */
    @Query("""
            select f from StoredFile f
            where f.deletedAt is not null
              and (:includeSensitive = true or f.sensitive = false)
              and f.folderId in (select d.id from Folder d where d.workspaceType = :type and d.workspaceId is null)
            order by f.deletedAt desc, f.id
            """)
    Page<StoredFile> findInternalTrash(@Param("type") FileWorkspaceType type,
            @Param("includeSensitive") boolean includeSensitive, Pageable pageable);

    // ---- maintenance : candidats (lecture simple) puis traitement fichier par fichier, sous verrou

    /** Envois interrompus : fiches {@code UPLOADING} creees avant {@code before}, les plus anciennes d'abord. */
    @Query("select f.id from StoredFile f where f.status = ma.agencysuite.files.domain.FileStatus.UPLOADING "
            + "and f.createdAt < :before order by f.createdAt, f.id")
    List<UUID> findAbandonedUploadIds(@Param("before") Instant before, Pageable limit);

    /** Analyses perdues : fiches {@code PENDING} hors corbeille non modifiees depuis {@code before}. */
    @Query("select f.id from StoredFile f where f.status = ma.agencysuite.files.domain.FileStatus.PENDING "
            + "and f.deletedAt is null and f.updatedAt < :before order by f.updatedAt, f.id")
    List<UUID> findLostScanIds(@Param("before") Instant before, Pageable limit);

    /** Corbeille a purger : fichiers supprimes avant {@code before}, les plus anciens d'abord. */
    @Query("select f.id from StoredFile f where f.deletedAt is not null and f.deletedAt < :before "
            + "order by f.deletedAt, f.id")
    List<UUID> findPurgeableIds(@Param("before") Instant before, Pageable limit);

    /**
     * Fiche verrouillee ({@code SELECT ... FOR UPDATE SKIP LOCKED}) jusqu'a la fin de la transaction de l'appelant : vide
     * si la fiche n'existe plus, ou si une autre instance la traite en ce moment (elle est alors sautee, jamais
     * attendue : deux instances ne traitent jamais le meme fichier). Le delai {@code -2} est la valeur
     * {@code SKIP_LOCKED} de Hibernate pour {@code jakarta.persistence.lock.timeout}.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "-2"))
    @Query("select f from StoredFile f where f.id = :id")
    Optional<StoredFile> lockSkippingLocked(@Param("id") UUID id);
}
