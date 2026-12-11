package ma.agencysuite.files.application;

import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import ma.agencysuite.files.FileWorkspaceGuard;
import ma.agencysuite.files.FileWorkspaceType;
import ma.agencysuite.files.application.FilesException.NotFound;
import ma.agencysuite.files.domain.Folder;
import ma.agencysuite.files.domain.StandardFolders;
import ma.agencysuite.files.infrastructure.FilesConstraints;
import ma.agencysuite.files.infrastructure.FolderRepository;
import ma.agencysuite.shared.tenant.TenantContext;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Ouverture d'un espace de fichiers (client, voyageur, interne) : verifie que l'espace existe, cree son
 * <b>arborescence type</b> a la premiere ouverture, et rend ses dossiers visibles de l'utilisateur.
 *
 * <p><b>Creation idempotente et concurrente</b> : deux ouvertures simultanees ne creent jamais de doublon. Chaque
 * appelant tente la creation des dossiers types manquants dans sa propre transaction courte ; les index uniques
 * {@code uk_folder_system_key} et {@code uk_folder_sibling_name} n'en laissent passer qu'une, et les autres, qui
 * recoivent la violation de l'une de ces contraintes (reconnue par son nom : un meme doublon les viole toutes les deux,
 * PostgreSQL signale la premiere verifiee), relisent le resultat du gagnant (meme principe que la premiere cle de
 * chiffrement d'une agence). Les dossiers types sont toujours inseres dans le meme ordre, donc sans interblocage.
 *
 * <p>Sans {@code identity.read}, les dossiers sensibles (Identite) ne sont pas listes.
 */
@Service
public class WorkspaceFolders {

    private final FolderRepository folders;
    private final WorkspaceGuards guards;
    private final TransactionTemplate readOnly;
    private final TransactionTemplate alwaysNew;

    WorkspaceFolders(FolderRepository folders, WorkspaceGuards guards, PlatformTransactionManager transactionManager) {
        this.folders = folders;
        this.guards = guards;
        this.readOnly = new TransactionTemplate(transactionManager);
        this.readOnly.setReadOnly(true);
        this.alwaysNew = new TransactionTemplate(transactionManager);
        this.alwaysNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /**
     * Dossiers de l'espace visibles de l'utilisateur courant, dossiers types d'abord (dans leur ordre d'affichage) puis
     * dossiers des utilisateurs par nom. Cree l'arborescence type si elle manque. L'ecriture ne depend pas de l'etat de la
     * fiche : l'arborescence d'une fiche archivee reste consultable.
     *
     * @param workspaceId client ou voyageur ; {@code null} pour l'espace interne
     * @throws NotFound si l'espace n'existe pas dans l'agence courante
     */
    public List<Folder> open(FileWorkspaceType type, UUID workspaceId) {
        ensureOpened(type, workspaceId);
        boolean sensitiveAllowed = FileAccess.canSeeSensitive();
        List<Folder> all = readOnly.execute(s -> list(type, workspaceId));
        return all.stream()
                .filter(folder -> sensitiveAllowed || !folder.isSensitive())
                .sorted(Comparator
                        .comparingInt((Folder folder) -> StandardFolders.rank(type, folder.getSystemKey()))
                        .thenComparing(Folder::getName, String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    /**
     * Verifie que l'espace existe dans l'agence courante et cree son arborescence type si elle manque (idempotent, sur
     * par concurrence). A appeler <b>avant</b> d'ecrire dans la racine de l'espace : un dossier de l'utilisateur ne doit
     * pas occuper la place d'un dossier type.
     *
     * @throws NotFound si l'espace n'existe pas dans l'agence courante
     */
    public void ensureOpened(FileWorkspaceType type, UUID workspaceId) {
        TenantContext.requireAgency();
        if (type != FileWorkspaceType.INTERNAL && workspaceId == null) {
            throw new NotFound();
        }
        FileWorkspaceGuard.Status status = readOnly.execute(s -> guards.status(type, workspaceId));
        if (status == FileWorkspaceGuard.Status.UNKNOWN) {
            throw new NotFound();
        }
        ensureStandardTree(type, workspaceId);
    }

    private void ensureStandardTree(FileWorkspaceType type, UUID workspaceId) {
        List<StandardFolders.Spec> expected = StandardFolders.of(type);
        if (missing(type, workspaceId, expected).isEmpty()) {
            return;
        }
        try {
            alwaysNew.executeWithoutResult(s -> {
                // Relecture dans la transaction : un autre appelant a pu creer une partie des dossiers entre-temps
                for (StandardFolders.Spec spec : missing(type, workspaceId, expected)) {
                    folders.saveAndFlush(Folder.system(type, workspaceId, spec.key(), spec.sensitive()));
                }
            });
        } catch (DataIntegrityViolationException e) {
            if (!FilesConstraints.isSystemFolderAlreadyCreated(e)) {
                throw e;
            }
            // Une autre ouverture simultanee a cree les dossiers types : on les relit. S'il en manque encore un, ce
            // n'etait pas une course (un autre dossier de meme nom occupe la place) : l'erreur reste une erreur.
            if (!missing(type, workspaceId, expected).isEmpty()) {
                throw e;
            }
        }
    }

    private List<StandardFolders.Spec> missing(FileWorkspaceType type, UUID workspaceId,
            List<StandardFolders.Spec> expected) {
        Set<String> existing = new HashSet<>(readOnly.execute(s -> list(type, workspaceId)).stream()
                .map(Folder::getSystemKey)
                .filter(key -> key != null)
                .collect(Collectors.toSet()));
        return expected.stream().filter(spec -> !existing.contains(spec.key())).toList();
    }

    private List<Folder> list(FileWorkspaceType type, UUID workspaceId) {
        return type == FileWorkspaceType.INTERNAL
                ? folders.findByWorkspaceTypeAndWorkspaceIdIsNull(type)
                : folders.findByWorkspaceTypeAndWorkspaceId(type, workspaceId);
    }
}
