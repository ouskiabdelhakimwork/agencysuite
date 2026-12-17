package ma.agencysuite.files.application;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import ma.agencysuite.files.FileWorkspaceType;
import ma.agencysuite.files.application.FilesException.FolderCycle;
import ma.agencysuite.files.application.FilesException.FolderNameTaken;
import ma.agencysuite.files.application.FilesException.FolderNotEmpty;
import ma.agencysuite.files.application.FilesException.FolderTooDeep;
import ma.agencysuite.files.application.FilesException.InvalidFolderName;
import ma.agencysuite.files.application.FilesException.MoveToOtherWorkspace;
import ma.agencysuite.files.application.FilesException.NotFound;
import ma.agencysuite.files.application.FilesException.ReservedFolderName;
import ma.agencysuite.files.application.FilesException.SensitiveMoveRefused;
import ma.agencysuite.files.application.FilesException.SystemFolderLocked;
import ma.agencysuite.files.domain.Folder;
import ma.agencysuite.files.domain.StandardFolders;
import ma.agencysuite.files.domain.StoredFile;
import ma.agencysuite.files.infrastructure.FilesConstraints;
import ma.agencysuite.files.infrastructure.FolderRepository;
import ma.agencysuite.files.infrastructure.StoredFileRepository;
import ma.agencysuite.shared.audit.AuditableEvent;
import ma.agencysuite.shared.document.FileNames;
import ma.agencysuite.shared.document.InvalidFileNameException;
import ma.agencysuite.shared.tenant.TenantContext;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Dossiers crees par les utilisateurs : creer, renommer, deplacer (dans le meme espace), supprimer (lot 2b).
 *
 * <p><b>Regles</b> (verifiees ici, et par la base pour ce qui peut l'etre : unicite du nom parmi les freres, cle etrangere
 * composee du parent) :
 * <ul>
 *   <li>profondeur maximale {@value FolderTree#MAX_DEPTH} (un dossier type est a la profondeur 1), jamais de cycle ;</li>
 *   <li>nom unique parmi les freres (409, contrainte reconnue par son nom), memes regles de nom qu'un fichier, et a la
 *       racine jamais le nom (casse ignoree) d'un dossier type de l'espace ;</li>
 *   <li>un dossier cree dans un dossier sensible est sensible ; un dossier sensible ne sort pas de l'arborescence
 *       sensible ; un dossier qui entre dans une arborescence sensible le devient, avec tout ce qu'il contient (dossiers
 *       et fichiers, corbeille comprise), et le deplacement demande {@code identity.read} (le dossier d'arrivee est
 *       introuvable sans elle) ;</li>
 *   <li>un dossier type n'est ni renomme, ni deplace, ni supprime (409) ;</li>
 *   <li>un dossier ne se supprime que s'il ne contient <b>ni sous-dossier ni fichier hors corbeille</b> ; ses fichiers de la
 *       corbeille sont alors rattaches au dossier Divers de l'espace (Identite pour un dossier sensible) et l'audit en
 *       garde le nombre ({@code FOLDER_DELETED}, {@code trashedFilesReassigned}) ;</li>
 *   <li>fiche archivee : aucune modification (409) ; tout utilisateur qui voit le dossier peut le modifier.</li>
 * </ul>
 *
 * <p>Audit : {@code FOLDER_CREATED}, {@code FOLDER_RENAMED}, {@code FOLDER_MOVED}, {@code FOLDER_DELETED}, avec des codes
 * et des identifiants, jamais un nom.
 */
@Service
public class FolderManagement {

    static final String AUDIT_ENTITY = "FOLDER";

    private final FileAccess access;
    private final FolderRepository folders;
    private final StoredFileRepository files;
    private final WorkspaceFolders workspaces;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate required;

    FolderManagement(FileAccess access, FolderRepository folders, StoredFileRepository files,
            WorkspaceFolders workspaces, ApplicationEventPublisher events,
            PlatformTransactionManager transactionManager) {
        this.access = access;
        this.folders = folders;
        this.files = files;
        this.workspaces = workspaces;
        this.events = events;
        this.required = new TransactionTemplate(transactionManager);
    }

    // ---- creer

    /**
     * Cree un dossier a la racine de l'espace (client, voyageur ou interne). L'arborescence type est creee d'abord si elle
     * manque.
     *
     * @param workspaceId client ou voyageur ; {@code null} pour l'espace interne
     * @throws NotFound si l'espace est inconnu de l'agence courante
     * @throws FilesException.WorkspaceArchived si la fiche est archivee
     */
    public Folder createInWorkspace(FileWorkspaceType type, UUID workspaceId, String name) {
        TenantContext.requireAgency();
        String valid = validName(name);
        workspaces.ensureOpened(type, workspaceId);
        return inTransaction(() -> {
            access.requireWritableWorkspace(type, workspaceId);
            if (isReservedAtRoot(type, valid)) {
                throw new ReservedFolderName();
            }
            return insert(Folder.child(type, workspaceId, null, valid, false));
        });
    }

    /**
     * Cree un dossier dans un dossier visible ; il herite de sa sensibilite.
     *
     * @throws NotFound si le dossier parent est inconnu, ou sensible sans {@code identity.read}
     * @throws FolderTooDeep si le nouveau dossier serait plus profond que {@value FolderTree#MAX_DEPTH}
     */
    public Folder createInFolder(UUID parentId, String name) {
        TenantContext.requireAgency();
        String valid = validName(name);
        return inTransaction(() -> {
            Folder parent = access.visibleFolder(parentId);
            access.requireWritable(parent);
            if (tree(parent).depth(parent) + 1 > FolderTree.MAX_DEPTH) {
                throw new FolderTooDeep();
            }
            return insert(Folder.child(parent.getWorkspaceType(), parent.getWorkspaceId(), parent.getId(), valid,
                    parent.isSensitive()));
        });
    }

    private Folder insert(Folder folder) {
        Folder saved = folders.saveAndFlush(folder);
        events.publishEvent(new AuditableEvent(TenantContext.requireAgency(), "FOLDER_CREATED", AUDIT_ENTITY,
                saved.getId().toString(), details("workspaceType", saved.getWorkspaceType().name(), "parent",
                        saved.getParentId())));
        return saved;
    }

    // ---- renommer

    /**
     * Renomme un dossier de l'utilisateur. Sans effet (ni ecriture ni audit) si le nom ne change pas.
     *
     * @throws SystemFolderLocked pour un dossier type
     * @throws FolderNameTaken si un frere porte deja ce nom
     */
    public Folder rename(UUID folderId, String name) {
        TenantContext.requireAgency();
        String valid = validName(name);
        return inTransaction(() -> {
            Folder folder = access.visibleFolder(folderId);
            access.requireWritable(folder);
            requireUserFolder(folder);
            if (folder.getName().equals(valid)) {
                return folder;
            }
            if (folder.getParentId() == null && isReservedAtRoot(folder.getWorkspaceType(), valid)) {
                throw new ReservedFolderName();
            }
            folder.rename(valid);
            folders.saveAndFlush(folder);
            events.publishEvent(new AuditableEvent(TenantContext.requireAgency(), "FOLDER_RENAMED", AUDIT_ENTITY,
                    folder.getId().toString(), Map.of()));
            return folder;
        });
    }

    // ---- deplacer

    /**
     * Deplace un dossier de l'utilisateur sous {@code newParentId} ({@code null} : a la racine de l'espace), dans le
     * meme espace.
     *
     * @throws SystemFolderLocked pour un dossier type
     * @throws MoveToOtherWorkspace si le dossier d'arrivee est dans un autre espace
     * @throws FolderCycle si le dossier d'arrivee est le dossier lui-meme ou l'un de ses descendants
     * @throws FolderTooDeep si le sous-arbre deplace depasserait la profondeur maximale
     * @throws SensitiveMoveRefused si le dossier est sensible et ne va pas dans un dossier sensible
     */
    public Folder move(UUID folderId, UUID newParentId) {
        TenantContext.requireAgency();
        return inTransaction(() -> {
            Folder folder = access.visibleFolder(folderId);
            access.requireWritable(folder);
            requireUserFolder(folder);
            Folder target = newParentId == null ? null : access.visibleFolder(newParentId);
            if (target != null) {
                access.requireWritable(target);
                if (!sameWorkspace(folder, target)) {
                    throw new MoveToOtherWorkspace();
                }
            }
            FolderTree tree = tree(folder);
            if (target != null && tree.isSelfOrDescendant(target, folder)) {
                throw new FolderCycle();
            }
            if (folder.isSensitive() && (target == null || !target.isSensitive())) {
                throw new SensitiveMoveRefused();
            }
            int newDepth = target == null ? 1 : tree.depth(target) + 1;
            if (newDepth + tree.height(folder) - 1 > FolderTree.MAX_DEPTH) {
                throw new FolderTooDeep();
            }
            if (Objects.equals(folder.getParentId(), newParentId)) {
                return folder;
            }
            if (target == null && isReservedAtRoot(folder.getWorkspaceType(), folder.getName())) {
                throw new ReservedFolderName();
            }
            boolean becomesSensitive = !folder.isSensitive() && target != null && target.isSensitive();
            UUID from = folder.getParentId();
            folder.moveTo(newParentId);
            if (becomesSensitive) {
                makeSubtreeSensitive(tree, folder);
            }
            folders.saveAndFlush(folder);
            events.publishEvent(new AuditableEvent(TenantContext.requireAgency(), "FOLDER_MOVED", AUDIT_ENTITY,
                    folder.getId().toString(), details("from", from, "to", newParentId, "sensitive", becomesSensitive)));
            return folder;
        });
    }

    /** Le dossier deplace entre dans une arborescence sensible : lui, ses descendants et tous leurs fichiers le deviennent. */
    private void makeSubtreeSensitive(FolderTree tree, Folder moved) {
        List<Folder> subtree = tree.subtree(moved);
        subtree.forEach(Folder::markSensitive);
        List<UUID> ids = subtree.stream().map(Folder::getId).toList();
        for (StoredFile file : files.findByFolderIdIn(ids)) {
            file.markSensitive();
        }
    }

    // ---- supprimer

    /**
     * Supprime un dossier de l'utilisateur, s'il ne contient ni sous-dossier ni fichier hors corbeille. Ses fichiers de la
     * corbeille sont rattaches au dossier Divers de l'espace (Identite s'il est sensible).
     *
     * @throws SystemFolderLocked pour un dossier type
     * @throws FolderNotEmpty si le dossier contient un sous-dossier ou un fichier hors corbeille
     */
    public void delete(UUID folderId) {
        TenantContext.requireAgency();
        try {
            inTransaction(() -> {
                deleteInTransaction(folderId);
                return null;
            });
        } catch (DataIntegrityViolationException e) {
            if (FilesConstraints.isFolderReference(e)) {
                // Un fichier ou un sous-dossier est arrive pendant la suppression : le dossier n'est plus vide
                throw new FolderNotEmpty();
            }
            throw e;
        }
    }

    private void deleteInTransaction(UUID folderId) {
        Folder folder = access.visibleFolder(folderId);
        access.requireWritable(folder);
        requireUserFolder(folder);
        if (folders.existsByParentId(folder.getId()) || files.countByFolderIdAndDeletedAtIsNull(folder.getId()) > 0) {
            throw new FolderNotEmpty();
        }
        List<StoredFile> trashed = files.findByFolderIdAndDeletedAtIsNotNull(folder.getId());
        Map<String, Object> details = details("workspaceType", folder.getWorkspaceType().name(),
                "trashedFilesReassigned", trashed.size());
        if (!trashed.isEmpty()) {
            Folder target = fallbackFolder(folder);
            // Un fichier ne vit jamais hors d'un dossier (V14 : folder_id obligatoire) : ceux de la corbeille passent au
            // dossier Divers (Identite s'ils sont sensibles) avant la suppression, et sont restaures la
            trashed.forEach(file -> file.moveTo(target.getId(), target.isSensitive()));
            files.flush();
            details.put("reassignedTo", target.getId().toString());
        }
        folders.delete(folder);
        folders.flush();
        events.publishEvent(new AuditableEvent(TenantContext.requireAgency(), "FOLDER_DELETED", AUDIT_ENTITY,
                folder.getId().toString(), details));
    }

    /** Dossier type qui accueille les fichiers de la corbeille d'un dossier supprime : Identite si sensible, sinon Divers. */
    private Folder fallbackFolder(Folder deleted) {
        String key = deleted.isSensitive() ? StandardFolders.IDENTITY : "MISC";
        var found = deleted.getWorkspaceType() == FileWorkspaceType.INTERNAL
                ? folders.findByWorkspaceTypeAndWorkspaceIdIsNullAndSystemKey(deleted.getWorkspaceType(), key)
                : folders.findByWorkspaceTypeAndWorkspaceIdAndSystemKey(deleted.getWorkspaceType(),
                        deleted.getWorkspaceId(), key);
        return found.orElseThrow(() -> new IllegalStateException("Dossier type " + key + " introuvable"));
    }

    // ---- outils

    private <T> T inTransaction(Supplier<T> work) {
        try {
            return required.execute(status -> work.get());
        } catch (DataIntegrityViolationException e) {
            if (FilesConstraints.isSiblingNameTaken(e)) {
                throw new FolderNameTaken();
            }
            if (FilesConstraints.isFolderReference(e)) {
                // Le dossier parent ou d'arrivee a ete supprime pendant l'operation
                throw new NotFound();
            }
            throw e;
        }
    }

    private FolderTree tree(Folder inWorkspaceOf) {
        List<Folder> all = inWorkspaceOf.getWorkspaceType() == FileWorkspaceType.INTERNAL
                ? folders.findByWorkspaceTypeAndWorkspaceIdIsNull(inWorkspaceOf.getWorkspaceType())
                : folders.findByWorkspaceTypeAndWorkspaceId(inWorkspaceOf.getWorkspaceType(),
                        inWorkspaceOf.getWorkspaceId());
        return new FolderTree(all);
    }

    private static boolean sameWorkspace(Folder a, Folder b) {
        return a.getWorkspaceType() == b.getWorkspaceType() && Objects.equals(a.getWorkspaceId(), b.getWorkspaceId());
    }

    private static void requireUserFolder(Folder folder) {
        if (folder.isSystem()) {
            throw new SystemFolderLocked();
        }
    }

    /** Vrai si {@code name} est, casse ignoree, la cle d'un dossier type de ce type d'espace (refuse a la racine). */
    private static boolean isReservedAtRoot(FileWorkspaceType type, String name) {
        return StandardFolders.of(type).stream().anyMatch(spec -> spec.key().equalsIgnoreCase(name));
    }

    /** Nom de dossier valide et normalise (memes regles qu'un nom de fichier), sans jamais reprendre la valeur refusee. */
    private static String validName(String name) {
        try {
            return FileNames.normalize(name);
        } catch (InvalidFileNameException e) {
            throw new InvalidFolderName();
        }
    }

    /** Details d'audit : paires cle, valeur ; les valeurs nulles sont omises ({@code Map.of} les refuse). */
    private static Map<String, Object> details(Object... keysAndValues) {
        Map<String, Object> details = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            Object value = keysAndValues[i + 1];
            if (value != null) {
                details.put((String) keysAndValues[i], value instanceof UUID uuid ? uuid.toString() : value);
            }
        }
        return details;
    }
}
