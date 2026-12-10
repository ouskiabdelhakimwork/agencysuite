package ma.agencysuite.files.application;

import java.util.UUID;
import ma.agencysuite.files.domain.FileStatus;
import ma.agencysuite.files.domain.StoredFile;
import ma.agencysuite.files.infrastructure.StoredFileRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Lecture des fichiers : liste d'un dossier (pagination comme le reste de l'API) et fiche d'un fichier. Les fichiers
 * de la corbeille et les envois en cours ne sont jamais listes. Sans {@code identity.read}, un dossier sensible et son
 * contenu sont introuvables (404, pas 403).
 *
 * <p>Les fichiers en quarantaine ou infectes sont listes, avec leur statut (et la signature du motif pour un fichier
 * infecte) : l'utilisateur doit voir que son fichier n'est pas disponible, et pourquoi.
 */
@Service
public class FileCatalog {

    public static final int MAX_PAGE_SIZE = 100;

    /** Ordres de tri de la liste. */
    public enum FileSort {
        NAME(Sort.by(Sort.Order.asc("name").ignoreCase(), Sort.Order.asc("id"))),
        NEWEST(Sort.by(Sort.Order.desc("createdAt"), Sort.Order.asc("id")));

        private final Sort sort;

        FileSort(Sort sort) {
            this.sort = sort;
        }

        Sort sort() {
            return sort;
        }
    }

    private final FileAccess access;
    private final StoredFileRepository files;

    FileCatalog(FileAccess access, StoredFileRepository files) {
        this.access = access;
        this.files = files;
    }

    /** Page de fichiers d'un dossier visible, hors corbeille. */
    @Transactional(readOnly = true)
    public Page<StoredFile> list(UUID folderId, FileSort sort, int page, int size) {
        if (page < 0 || size < 1 || size > MAX_PAGE_SIZE) {
            throw new IllegalArgumentException("Pagination hors limites");
        }
        access.visibleFolder(folderId);
        return files.findByFolderIdAndDeletedAtIsNullAndStatusNot(folderId, FileStatus.UPLOADING,
                PageRequest.of(page, size, sort.sort()));
    }

    /** Fiche d'un fichier visible, hors corbeille. */
    @Transactional(readOnly = true)
    public StoredFile get(UUID fileId) {
        return access.visibleFile(fileId);
    }
}
