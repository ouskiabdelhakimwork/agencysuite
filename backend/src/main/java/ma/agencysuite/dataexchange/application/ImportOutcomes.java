package ma.agencysuite.dataexchange.application;

import java.util.Map;
import java.util.UUID;
import ma.agencysuite.dataexchange.domain.ImportJob;
import ma.agencysuite.dataexchange.domain.ImportRowStatus;
import ma.agencysuite.dataexchange.domain.ImportStatus;
import ma.agencysuite.dataexchange.domain.RejectionReason;
import ma.agencysuite.dataexchange.infrastructure.ImportRowRepository;
import ma.agencysuite.iam.IamApi;
import ma.agencysuite.shared.security.PermissionCode;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/** Droit de l'auteur et echec definitif, communs aux taches. */
@Component
class ImportOutcomes {

    private final IamApi iam;
    private final ImportRowRepository rows;
    private final ImportFiles files;
    private final ApplicationEventPublisher events;

    ImportOutcomes(IamApi iam, ImportRowRepository rows, ImportFiles files, ApplicationEventPublisher events) {
        this.iam = iam;
        this.rows = rows;
        this.files = files;
        this.events = events;
    }

    /** Une tache qui agit au nom de l'auteur le reverifie a chaque execution. */
    boolean importerAllowed(ImportJob job) {
        UUID importer = job.getCreatedBy();
        return importer != null && iam.isActiveMemberWithPermission(importer, PermissionCode.DATA_IMPORT);
    }

    /**
     * Echec definitif, dans la transaction de l'appelant : valeurs effacees, journal ({@code IMPORT_FAILED}), fichier
     * efface une fois la transaction validee. Ce qui a deja ete cree reste et est compte.
     */
    void fail(ImportJob job, RejectionReason reason) {
        int imported = Math.toIntExact(rows.countByJobIdAndStatus(job.getId(), ImportRowStatus.IMPORTED));
        rows.eraseValues(job.getId());
        if (job.getStatus() == ImportStatus.APPLYING) {
            job.failWhileApplying(reason, imported);
        } else {
            job.fail(reason);
        }
        events.publishEvent(ImportTasks.audit("IMPORT_FAILED", job,
                Map.of("reason", reason.code(), "rowsImported", imported)));
        files.deleteAfterCommit(job);
    }
}
