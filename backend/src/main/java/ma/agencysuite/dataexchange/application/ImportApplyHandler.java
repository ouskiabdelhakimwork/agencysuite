package ma.agencysuite.dataexchange.application;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import ma.agencysuite.dataexchange.domain.ImportJob;
import ma.agencysuite.dataexchange.domain.ImportRow;
import ma.agencysuite.dataexchange.domain.ImportRowStatus;
import ma.agencysuite.dataexchange.domain.ImportStatus;
import ma.agencysuite.dataexchange.domain.RejectionReason;
import ma.agencysuite.dataexchange.domain.RowIssue;
import ma.agencysuite.dataexchange.infrastructure.ImportJobRepository;
import ma.agencysuite.dataexchange.infrastructure.ImportRowRepository;
import ma.agencysuite.shared.security.Actor;
import ma.agencysuite.shared.security.ActorContext;
import ma.agencysuite.shared.security.CurrentUser;
import ma.agencysuite.shared.security.UserContext;
import ma.agencysuite.shared.tasks.PhasedTaskHandler;
import ma.agencysuite.shared.tasks.TaskContext;
import ma.agencysuite.shared.tasks.TaskQueue;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Application d'un import, au nom de son auteur : une tache par paquet de {@value #BATCH_SIZE} lignes, qui programme
 * la suivante. Au debut de chaque paquet, les droits de l'auteur sont relus et son contexte est ouvert, comme pour une
 * requete HTTP.
 *
 * <p>Les lignes sont traitees hors de la transaction de la tache : un import ne tient qu'<b>une connexion</b> a la
 * fois. Chaque ligne a sa propre transaction, qui porte a la fois la fiche creee et {@code created_entity_id} : une
 * ligne en echec n'empeche pas les autres, et une tache rejouee ne recree rien. Une ecriture concurrente de la meme
 * ligne echoue sur sa version, ce qui annule aussi la fiche. La fin du paquet (etat de l'import ou tache suivante)
 * est atomique avec la fin de la tache.
 */
@Component
class ImportApplyHandler implements PhasedTaskHandler {

    static final int BATCH_SIZE = 100;
    static final String ROW_FAILED = "import-row-failed";

    private static final Logger LOG = LoggerFactory.getLogger(ImportApplyHandler.class);

    private final ImportJobRepository jobs;
    private final ImportRowRepository rows;
    private final RecordImporters importers;
    private final ImportOutcomes outcomes;
    private final TaskQueue queue;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate perRow;
    private final TransactionTemplate read;

    ImportApplyHandler(ImportJobRepository jobs, ImportRowRepository rows, RecordImporters importers,
            ImportOutcomes outcomes, TaskQueue queue, ApplicationEventPublisher events,
            PlatformTransactionManager transactionManager) {
        this.jobs = jobs;
        this.rows = rows;
        this.importers = importers;
        this.outcomes = outcomes;
        this.queue = queue;
        this.events = events;
        this.perRow = new TransactionTemplate(transactionManager);
        this.read = new TransactionTemplate(transactionManager);
        this.read.setReadOnly(true);
    }

    @Override
    public String type() {
        return ImportTasks.APPLY;
    }

    @Override
    public Runnable work(TaskContext context) {
        UUID jobId = context.uuid(ImportTasks.JOB_ID);
        ImportJob job = read.execute(status -> applying(jobId).orElse(null));
        if (job == null) {
            return () -> {
            };
        }
        Optional<CurrentUser> importer = outcomes.importer(job);
        if (importer.isEmpty()) {
            return () -> applying(jobId)
                    .ifPresent(found -> outcomes.fail(found, RejectionReason.IMPORTER_NOT_ALLOWED));
        }
        CurrentUser user = importer.get();
        RecordImporter records = importers.of(job.getEntityType());
        for (UUID rowId : read.execute(status -> rows.findIdsToImport(jobId, Limit.of(BATCH_SIZE)))) {
            ActorContext.runAs(Actor.agencyUser(user.userId()),
                    () -> UserContext.runAs(user, () -> importRowOrMarkFailed(records, rowId, user.userId())));
        }
        return () -> applying(jobId).ifPresent(this::conclude);
    }

    @Override
    public void onFailedForGood(TaskContext context) {
        applying(context.uuid(ImportTasks.JOB_ID))
                .ifPresent(job -> outcomes.fail(job, RejectionReason.APPLY_FAILED));
    }

    private Optional<ImportJob> applying(UUID jobId) {
        return jobs.findById(jobId).filter(job -> job.getStatus() == ImportStatus.APPLYING);
    }

    /** Fin du paquet : l'import est termine, ou la tache du paquet suivant est programmee. */
    private void conclude(ImportJob job) {
        if (rows.findIdsToImport(job.getId(), Limit.of(1)).isEmpty()) {
            finish(job);
        } else {
            queue.enqueue(ImportTasks.APPLY, ImportTasks.payload(job));
        }
    }

    /**
     * Une erreur propre a la ligne la passe en ERROR, sans bloquer les suivantes. Une erreur passagere (base
     * indisponible, ecriture concurrente) remonte : la tache est rejouee.
     */
    private void importRowOrMarkFailed(RecordImporter records, UUID rowId, UUID importer) {
        try {
            importRow(records, rowId, importer);
        } catch (TransientDataAccessException | DataAccessResourceFailureException | TransactionException e) {
            throw e;
        } catch (RuntimeException e) {
            // Classe de l'exception seulement : son message peut citer une valeur du fichier
            LOG.error("Ligne d'import en echec : ligne={}, exception={}", rowId, e.getClass().getSimpleName());
            markFailed(rowId, List.of(new RowIssue(null, ROW_FAILED)));
        }
    }

    private void markFailed(UUID rowId, List<RowIssue> issues) {
        perRow.executeWithoutResult(status -> rows.findById(rowId)
                .filter(ImportRow::isToImport)
                .ifPresent(row -> row.failed(issues)));
    }

    private void importRow(RecordImporter records, UUID rowId, UUID importer) {
        List<RowIssue> refused = perRow.execute(status -> {
            ImportRow row = rows.findById(rowId).orElse(null);
            if (row == null || !row.isToImport() || row.getRowValues() == null) {
                return List.<RowIssue>of();
            }
            RecordImporter.Prepared prepared = records.prepare(row.getRowValues(), importer, new ArrayList<>());
            if (!prepared.errors().isEmpty()) {
                return prepared.errors();
            }
            return switch (prepared.create().apply(row.isForce())) {
                case RecordImporter.Imported imported -> {
                    row.imported(imported.id());
                    yield List.<RowIssue>of();
                }
                case RecordImporter.Refused refusal -> {
                    status.setRollbackOnly();
                    yield refusal.issues();
                }
            };
        });
        if (!refused.isEmpty()) {
            // Transaction a part : celle de la creation a ete annulee
            markFailed(rowId, refused);
        }
    }

    private void finish(ImportJob job) {
        int imported = count(job, ImportRowStatus.IMPORTED);
        int errors = count(job, ImportRowStatus.ERROR);
        job.applied(imported, errors);
        // Au nom de l'auteur, comme les fiches creees
        ActorContext.runAs(Actor.agencyUser(job.getCreatedBy()), () -> events.publishEvent(ImportTasks.audit(
                "IMPORT_APPLIED", job, Map.of("rowsTotal", job.getRowsTotal(), "rowsImported", imported,
                        "rowsError", errors, "rowsSkipped", count(job, ImportRowStatus.SKIPPED)))));
    }

    private int count(ImportJob job, ImportRowStatus status) {
        return Math.toIntExact(rows.countByJobIdAndStatus(job.getId(), status));
    }
}
