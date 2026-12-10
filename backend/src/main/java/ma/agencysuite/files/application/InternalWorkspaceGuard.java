package ma.agencysuite.files.application;

import java.util.UUID;
import ma.agencysuite.files.FileWorkspaceGuard;
import ma.agencysuite.files.FileWorkspaceType;
import org.springframework.stereotype.Component;

/**
 * Espace interne de l'agence ({@code INTERNAL}) : un seul par agence, sans fiche ni identifiant, toujours actif. Gere
 * par le module files lui-meme (aucun autre module n'en est proprietaire).
 */
@Component
class InternalWorkspaceGuard implements FileWorkspaceGuard {

    @Override
    public FileWorkspaceType workspaceType() {
        return FileWorkspaceType.INTERNAL;
    }

    @Override
    public Status status(UUID workspaceId) {
        return workspaceId == null ? Status.ACTIVE : Status.UNKNOWN;
    }
}
