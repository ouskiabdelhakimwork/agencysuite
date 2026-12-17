package ma.agencysuite.files.application;

import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import ma.agencysuite.files.application.FilesException.MoveToOtherWorkspace;
import ma.agencysuite.files.application.FilesException.NotFound;
import ma.agencysuite.files.application.FilesException.SensitiveMoveRefused;
import ma.agencysuite.files.domain.FileStatus;
import ma.agencysuite.files.domain.Folder;
import ma.agencysuite.files.domain.StoredFile;
import ma.agencysuite.files.infrastructure.FilesConstraints;
import ma.agencysuite.files.infrastructure.StoredFileRepository;
import ma.agencysuite.shared.audit.AuditableEvent;
import ma.agencysuite.shared.document.FileNames;
import ma.agencysuite.shared.security.ActorContext;
import ma.agencysuite.shared.tenant.TenantContext;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Gestion d'un fichier depose : renommer, deplacer, mettre a la corbeille, restaurer (lot 2b).
 *
 * <p><b>Droits</b> : tout utilisateur qui <b>voit</b> le fichier peut le renommer et le deplacer (hypothese : aucune
 * donnee n'est perdue, tout est inscrit a l'audit) ; supprimer et restaurer sont reserves a l'auteur du fichier ou a
 * {@code files.manage}. Un fichier sensible est introuvable sans {@code identity.read}. Fiche archivee (client,
 * voyageur) : aucune modification (409), y compris supprimer et restaurer.
 *
 * <p><b>Renommer</b> : memes regles de nom qu'au depot ; l'extension doit rester coherente avec le type <b>detecte</b>
 * (415, raison {@code EXTENSION_MISMATCH}). <b>Deplacer</b> : dans le meme espace ; un fichier sensible ne sort pas d'un
 * dossier sensible ; un fichier qui entre dans un dossier sensible le devient (le dossier d'arrivee est introuvable sans
 * {@code identity.read}, ce qui fait demander cette permission).
 *
 * <p><b>Corbeille</b> : {@code deleted_at} et {@code deleted_by} ; le fichier disparait des listes, n'est ni
 * telechargeable ni analysable, et <b>compte dans le quota jusqu'a la purge</b> (maintenance). <b>Restaurer</b> : le
 * fichier est remis dans son dossier (un dossier supprime a rattache ses fichiers de la corbeille a Divers ou Identite,
 * voir {@link FolderManagement}) ; si le nom y est deja pris, un suffixe {@code " (2)"}, {@code " (3)"}... est ajoute
 * avant l'extension. Un fichier encore en attente d'analyse recoit une nouvelle tache d'analyse (celle qui existait a
 * ignore le fichier pendant qu'il etait a la corbeille).
 *
 * <p>Audit : {@code FILE_RENAMED}, {@code FILE_MOVED}, {@code FILE_DELETED}, {@code FILE_RESTORED} (identifiants et codes,
 * jamais de nom).
 */
@Service
public class FileManagement {

    /**
     * Fichier restaure : sa fiche, le dossier ou il a ete remis (pour que l'interface le dise a l'utilisateur) et si son
     * nom a recu un suffixe.
     */
    public record Restored(StoredFile file, Folder folder, boolean renamed) {
    }

    private final FileAccess access;
    private final StoredFileRepository files;
    private final FileScans scans;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final TransactionTemplate required;

    FileManagement(FileAccess access, StoredFileRepository files, FileScans scans, ApplicationEventPublisher events,
            Clock clock, PlatformTransactionManager transactionManager) {
        this.access = access;
        this.files = files;
        this.scans = scans;
        this.events = events;
        this.clock = clock;
        this.required = new TransactionTemplate(transactionManager);
    }

    // ---- renommer

    /**
     * @throws ma.agencysuite.shared.document.InvalidFileNameException si le nom est refuse
     * @throws FilesException.TypeRejected si l'extension ne correspond pas au type detecte du fichier
     */
    public StoredFile rename(UUID fileId, String name) {
        TenantContext.requireAgency();
        String valid = FileNames.normalize(name);
        return inTransaction(() -> {
            StoredFile file = access.visibleFile(fileId);
            access.requireWritable(access.folderOf(file));
            FileTypePolicy.check(file.getContentType(), valid);
            if (file.getName().equals(valid)) {
                return file;
            }
            file.rename(valid);
            files.saveAndFlush(file);
            events.publishEvent(new AuditableEvent(TenantContext.requireAgency(), "FILE_RENAMED",
                    FileUploads.AUDIT_ENTITY, file.getId().toString(), Map.of()));
            return file;
        });
    }

    // ---- deplacer

    /**
     * @throws NotFound si le fichier ou le dossier d'arrivee est inconnu ou invisible
     * @throws MoveToOtherWorkspace si le dossier d'arrivee est dans un autre espace
     * @throws SensitiveMoveRefused si le fichier est sensible et le dossier d'arrivee ne l'est pas
     */
    public StoredFile move(UUID fileId, UUID targetFolderId) {
        TenantContext.requireAgency();
        return inTransaction(() -> {
            StoredFile file = access.visibleFile(fileId);
            Folder source = access.folderOf(file);
            access.requireWritable(source);
            Folder target = access.visibleFolder(targetFolderId);
            access.requireWritable(target);
            if (source.getWorkspaceType() != target.getWorkspaceType()
                    || !Objects.equals(source.getWorkspaceId(), target.getWorkspaceId())) {
                throw new MoveToOtherWorkspace();
            }
            if (file.isSensitive() && !target.isSensitive()) {
                throw new SensitiveMoveRefused();
            }
            if (file.getFolderId().equals(target.getId())) {
                return file;
            }
            boolean becomesSensitive = !file.isSensitive() && target.isSensitive();
            UUID from = file.getFolderId();
            file.moveTo(target.getId(), target.isSensitive());
            files.saveAndFlush(file);
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("from", from.toString());
            details.put("to", target.getId().toString());
            details.put("sensitive", becomesSensitive);
            events.publishEvent(new AuditableEvent(TenantContext.requireAgency(), "FILE_MOVED",
                    FileUploads.AUDIT_ENTITY, file.getId().toString(), details));
            return file;
        });
    }

    // ---- corbeille

    /**
     * Met le fichier a la corbeille. Reserve a l'auteur ou a {@code files.manage}.
     *
     * @throws FilesException.PermissionRequired si l'utilisateur n'est ni l'auteur ni le gerant
     */
    public void delete(UUID fileId) {
        TenantContext.requireAgency();
        inTransaction(() -> {
            StoredFile file = access.visibleFile(fileId);
            access.requireAuthorOrManager(file);
            access.requireWritable(access.folderOf(file));
            file.moveToTrash(clock.instant(), ActorContext.current().id());
            files.saveAndFlush(file);
            events.publishEvent(new AuditableEvent(TenantContext.requireAgency(), "FILE_DELETED",
                    FileUploads.AUDIT_ENTITY, file.getId().toString(), Map.of()));
            return null;
        });
    }

    /**
     * Restaure un fichier de la corbeille, dans son dossier, avec un suffixe si le nom y est deja pris. Reserve a
     * l'auteur ou a {@code files.manage}.
     *
     * @throws NotFound si le fichier n'est pas a la corbeille, ou est sensible sans {@code identity.read}
     */
    public Restored restore(UUID fileId) {
        TenantContext.requireAgency();
        return inTransaction(() -> {
            StoredFile file = access.trashedFile(fileId);
            access.requireAuthorOrManager(file);
            Folder folder = access.folderOf(file);
            access.requireWritable(folder);
            List<String> taken = files.findLiveNames(folder.getId(), file.getId());
            String name = FileNames.uniqueName(file.getName(), taken);
            boolean renamed = !name.equals(file.getName());
            file.restore();
            if (renamed) {
                file.rename(name);
            }
            files.saveAndFlush(file);
            if (file.getStatus() == FileStatus.PENDING) {
                // La tache d'analyse a ignore ce fichier pendant qu'il etait a la corbeille : une nouvelle l'analysera
                scans.schedule(file);
            }
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("folder", folder.getId().toString());
            details.put("renamed", renamed);
            events.publishEvent(new AuditableEvent(TenantContext.requireAgency(), "FILE_RESTORED",
                    FileUploads.AUDIT_ENTITY, file.getId().toString(), details));
            return new Restored(file, folder, renamed);
        });
    }

    private <T> T inTransaction(Supplier<T> work) {
        try {
            return required.execute(status -> work.get());
        } catch (DataIntegrityViolationException e) {
            if (FilesConstraints.isFolderReference(e)) {
                // Le dossier d'arrivee a ete supprime pendant l'operation
                throw new NotFound();
            }
            throw e;
        }
    }
}
