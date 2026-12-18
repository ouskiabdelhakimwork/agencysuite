package ma.agencysuite.dataexchange.application;

import java.util.Map;
import java.util.Optional;
import ma.agencysuite.dataexchange.domain.ImportJob;
import ma.agencysuite.dataexchange.domain.ImportRowStatus;
import ma.agencysuite.dataexchange.domain.ImportStatus;
import ma.agencysuite.dataexchange.domain.RejectionReason;
import ma.agencysuite.dataexchange.infrastructure.ImportRowRepository;
import ma.agencysuite.iam.IamApi;
import ma.agencysuite.shared.security.CurrentUser;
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

    /**
     * L'auteur de l'import, avec ses permissions du moment, s'il est toujours actif et a toujours {@code data.import}
     * et le droit d'ecriture de la fiche importee ({@code crm.write} ou {@code supplier.write}). Une tache qui agit
     * en son nom le relit a chaque execution.
     */
    Optional<CurrentUser> importer(ImportJob job) {
        return Optional.ofNullable(job.getCreatedBy())
                .flatMap(iam::findActiveMember)
                .filter(user -> user.has(PermissionCode.DATA_IMPORT)
                        && user.has(job.getEntityType().writePermission()));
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
