package ma.agencysuite.files.infrastructure;

import java.util.List;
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
}
