package ma.agencysuite.files.application;

import java.util.UUID;
import ma.agencysuite.files.FileWorkspaceGuard;
import ma.agencysuite.files.FileWorkspaceType;
import ma.agencysuite.files.application.FilesException.NotFound;
import ma.agencysuite.files.application.FilesException.PermissionRequired;
import ma.agencysuite.files.application.FilesException.WorkspaceArchived;
import ma.agencysuite.files.domain.FileStatus;
import ma.agencysuite.files.domain.Folder;
import ma.agencysuite.files.domain.StoredFile;
import ma.agencysuite.files.infrastructure.FolderRepository;
import ma.agencysuite.files.infrastructure.StoredFileRepository;
import ma.agencysuite.shared.security.CurrentUser;
import ma.agencysuite.shared.security.PermissionCode;
import ma.agencysuite.shared.security.UserContext;
import ma.agencysuite.shared.tenant.TenantContext;
import org.springframework.stereotype.Component;

/**
 * Regles d'acces du module, au meme endroit pour tous les cas d'usage : ce que l'utilisateur courant voit, et ce
 * qu'il peut faire. Agit dans le perimetre de l'appelant (une agence, sinon {@link IllegalStateException}) et ne lit
 * que par les depots filtres par agence : l'identifiant d'une autre agence est introuvable (404), jamais interdit.
 *
 * <p><b>Dossiers sensibles</b> (Identite) : sans {@code identity.read}, le dossier et son contenu sont
 * <b>introuvables</b> (404, pas 403, pour ne pas reveler leur existence).
 */
@Component
class FileAccess {

    private final FolderRepository folders;
    private final StoredFileRepository files;
    private final WorkspaceGuards guards;

    FileAccess(FolderRepository folders, StoredFileRepository files, WorkspaceGuards guards) {
        this.folders = folders;
        this.files = files;
        this.guards = guards;
    }

    /** Vrai si l'utilisateur courant a {@code identity.read} (sans utilisateur courant : faux, ferme par defaut). */
    static boolean canSeeSensitive() {
        return UserContext.current().map(user -> user.has(PermissionCode.IDENTITY_READ)).orElse(false);
    }

    /** Utilisateur courant ; echoue sans (erreur de programmation : toutes les routes d'agence en ont un). */
    static CurrentUser currentUser() {
        TenantContext.requireAgency();
        return UserContext.require();
    }

    /** Dossier visible de l'utilisateur dans l'agence courante, sinon 404. */
    Folder visibleFolder(UUID folderId) {
        TenantContext.requireAgency();
        return folders.findById(folderId)
                .filter(folder -> !folder.isSensitive() || canSeeSensitive())
                .orElseThrow(NotFound::new);
    }

    /**
     * Fichier visible de l'agence courante, sinon 404 : hors corbeille, pas un envoi en cours ({@code UPLOADING} : la
     * fiche n'existe pour l'utilisateur qu'une fois le contenu stocke), et pas sensible sans {@code identity.read}.
     */
    StoredFile visibleFile(UUID fileId) {
        TenantContext.requireAgency();
        return files.findById(fileId)
                .filter(file -> !file.isDeleted())
                .filter(file -> file.getStatus() != FileStatus.UPLOADING)
                .filter(file -> !file.isSensitive() || canSeeSensitive())
                .orElseThrow(NotFound::new);
    }

    /**
     * Fichier de la <b>corbeille</b> visible de l'agence courante, sinon 404 : un fichier qui n'est pas supprime est
     * introuvable ici (on ne restaure que ce qui est a la corbeille), et un fichier sensible l'est aussi sans
     * {@code identity.read}.
     */
    StoredFile trashedFile(UUID fileId) {
        TenantContext.requireAgency();
        return files.findById(fileId)
                .filter(StoredFile::isDeleted)
                .filter(file -> !file.isSensitive() || canSeeSensitive())
                .orElseThrow(NotFound::new);
    }

    /** Dossier d'un fichier (la cle etrangere composee garantit qu'il existe, dans la meme agence). */
    Folder folderOf(StoredFile file) {
        return folders.findById(file.getFolderId())
                .orElseThrow(() -> new IllegalStateException("Dossier du fichier introuvable"));
    }

    /** Refuse (404) un espace client ou voyageur inconnu de l'agence courante ; l'espace interne existe toujours. */
    void requireExistingWorkspace(FileWorkspaceType type, UUID workspaceId) {
        TenantContext.requireAgency();
        if (type != FileWorkspaceType.INTERNAL && workspaceId == null
                || guards.status(type, workspaceId) == FileWorkspaceGuard.Status.UNKNOWN) {
            throw new NotFound();
        }
    }

    /**
     * Refuse l'ecriture dans l'espace du dossier si sa fiche est archivee (409) ou introuvable (404) : depot,
     * renommage, deplacement, suppression, restauration et modification des dossiers. Lecture et telechargement restent
     * permis.
     */
    void requireWritable(Folder folder) {
        requireWritableWorkspace(folder.getWorkspaceType(), folder.getWorkspaceId());
    }

    /** Comme {@link #requireWritable(Folder)}, pour un espace connu par son type et son identifiant. */
    void requireWritableWorkspace(FileWorkspaceType type, UUID workspaceId) {
        FileWorkspaceGuard.Status status = guards.status(type, workspaceId);
        switch (status) {
            case ACTIVE -> { }
            case ARCHIVED -> throw new WorkspaceArchived();
            case UNKNOWN -> throw new NotFound();
        }
    }

    /** Auteur du fichier, ou permission {@code files.manage} : sinon 403. */
    void requireAuthorOrManager(StoredFile file) {
        CurrentUser user = currentUser();
        boolean author = user.userId().equals(file.getCreatedBy());
        if (!author && !user.has(PermissionCode.FILES_MANAGE)) {
            throw new PermissionRequired(PermissionCode.FILES_MANAGE);
        }
    }
}
