package ma.agencysuite.files.infrastructure;

import java.util.UUID;
import ma.agencysuite.files.domain.FileStatus;
import ma.agencysuite.files.domain.StoredFile;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

/** Fichiers de l'agence courante (filtre @TenantId + RLS). */
public interface StoredFileRepository extends JpaRepository<StoredFile, UUID> {

    /**
     * Fichiers d'un dossier hors corbeille et sans les envois en cours ({@code excluded} : {@code UPLOADING}), dans
     * l'ordre du {@code Pageable}.
     */
    Page<StoredFile> findByFolderIdAndDeletedAtIsNullAndStatusNot(UUID folderId, FileStatus excluded,
            Pageable pageable);
}
