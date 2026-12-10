package ma.agencysuite.files.application;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import ma.agencysuite.files.FileWorkspaceGuard;
import ma.agencysuite.files.FileWorkspaceType;
import org.springframework.stereotype.Component;

/**
 * Les {@link FileWorkspaceGuard} de l'application, un par type d'espace. Un type sans implementation (module absent)
 * donne un espace {@code UNKNOWN} : ferme par defaut. Deux implementations pour un meme type font echouer le
 * demarrage.
 */
@Component
class WorkspaceGuards {

    private final Map<FileWorkspaceType, FileWorkspaceGuard> byType = new EnumMap<>(FileWorkspaceType.class);

    WorkspaceGuards(List<FileWorkspaceGuard> guards) {
        for (FileWorkspaceGuard guard : guards) {
            FileWorkspaceGuard previous = byType.put(guard.workspaceType(), guard);
            if (previous != null) {
                throw new IllegalStateException("Deux FileWorkspaceGuard pour l'espace " + guard.workspaceType()
                        + " : " + previous.getClass().getName() + " et " + guard.getClass().getName());
            }
        }
    }

    /** Etat de l'espace dans l'agence courante ; {@code workspaceId} est nul pour l'espace interne. */
    FileWorkspaceGuard.Status status(FileWorkspaceType type, UUID workspaceId) {
        FileWorkspaceGuard guard = byType.get(type);
        return guard == null ? FileWorkspaceGuard.Status.UNKNOWN : guard.status(workspaceId);
    }
}
