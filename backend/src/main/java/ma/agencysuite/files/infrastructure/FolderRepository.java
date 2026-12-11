package ma.agencysuite.files.infrastructure;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import ma.agencysuite.files.FileWorkspaceType;
import ma.agencysuite.files.domain.Folder;
import org.springframework.data.jpa.repository.JpaRepository;

/** Dossiers de l'agence courante (filtre @TenantId + RLS). */
public interface FolderRepository extends JpaRepository<Folder, UUID> {

    /** Dossiers d'un espace client ou voyageur. */
    List<Folder> findByWorkspaceTypeAndWorkspaceId(FileWorkspaceType workspaceType, UUID workspaceId);

    /** Dossiers de l'espace interne de l'agence (pas d'identifiant d'espace). */
    List<Folder> findByWorkspaceTypeAndWorkspaceIdIsNull(FileWorkspaceType workspaceType);

    /** Dossier type d'un espace client ou voyageur. */
    Optional<Folder> findByWorkspaceTypeAndWorkspaceIdAndSystemKey(FileWorkspaceType workspaceType, UUID workspaceId,
            String systemKey);

    /** Dossier type de l'espace interne. */
    Optional<Folder> findByWorkspaceTypeAndWorkspaceIdIsNullAndSystemKey(FileWorkspaceType workspaceType,
            String systemKey);

    /** Vrai si le dossier a au moins un sous-dossier. */
    boolean existsByParentId(UUID parentId);
}
