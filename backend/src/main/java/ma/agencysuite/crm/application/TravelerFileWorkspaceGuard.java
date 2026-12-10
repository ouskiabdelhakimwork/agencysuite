package ma.agencysuite.crm.application;

import java.util.UUID;
import ma.agencysuite.crm.infrastructure.TravelerRepository;
import ma.agencysuite.files.FileWorkspaceGuard;
import ma.agencysuite.files.FileWorkspaceType;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Espace de fichiers d'un voyageur (module files, etape 6, lot 2) : dit au module files si la fiche voyageur existe
 * dans l'agence courante et si elle est archivee, sans que files lise la table {@code traveler}. Lit dans le
 * perimetre de l'appelant (filtre d'agence + RLS) : un voyageur d'une autre agence est {@code UNKNOWN}. N'ouvre aucun
 * perimetre.
 */
@Component
class TravelerFileWorkspaceGuard implements FileWorkspaceGuard {

    private final TravelerRepository travelers;

    TravelerFileWorkspaceGuard(TravelerRepository travelers) {
        this.travelers = travelers;
    }

    @Override
    public FileWorkspaceType workspaceType() {
        return FileWorkspaceType.TRAVELER;
    }

    @Override
    @Transactional(readOnly = true)
    public Status status(UUID workspaceId) {
        if (workspaceId == null) {
            return Status.UNKNOWN;
        }
        return travelers.findById(workspaceId)
                .map(traveler -> traveler.isArchived() ? Status.ARCHIVED : Status.ACTIVE)
                .orElse(Status.UNKNOWN);
    }
}
