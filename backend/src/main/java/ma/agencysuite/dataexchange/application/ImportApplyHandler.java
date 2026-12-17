package ma.agencysuite.dataexchange.application;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import ma.agencysuite.crm.CustomerImportApi;
import ma.agencysuite.dataexchange.domain.CustomerImportField;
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
import ma.agencysuite.shared.tasks.TaskContext;
import ma.agencysuite.shared.tasks.TaskHandler;
import ma.agencysuite.shared.tasks.TaskQueue;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Application d'un import, au nom de son auteur : une tache par paquet de {@value #BATCH_SIZE} lignes, qui programme
 * la suivante. Le droit de l'auteur est reverifie au debut de chaque paquet.
 *
 * <p>Chaque ligne a sa propre transaction, qui porte a la fois la fiche creee et {@code created_entity_id} : une ligne
 * en echec n'empeche pas les autres, et une tache rejouee ne recree rien. Une ecriture concurrente de la meme ligne
 * echoue sur sa version, ce qui annule aussi la fiche.
 */
@Component
class ImportApplyHandler implements TaskHandler {

    static final int BATCH_SIZE = 100;
    static final String POSSIBLE_DUPLICATE = "possible-duplicate";
    static final String ROW_FAILED = "import-row-failed";

    private static final Logger LOG = LoggerFactory.getLogger(ImportApplyHandler.class);

    private final ImportJobRepository jobs;
    private final ImportRowRepository rows;
    private final CustomerRowMapper mapper;
    private final CustomerImportApi customers;
    private final ImportOutcomes outcomes;
    private final TaskQueue queue;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate perRow;

    ImportApplyHandler(ImportJobRepository jobs, ImportRowRepository rows, CustomerRowMapper mapper,
            CustomerImportApi customers, ImportOutcomes outcomes, TaskQueue queue, ApplicationEventPublisher events,
            PlatformTransactionManager transactionManager) {
        this.jobs = jobs;
        this.rows = rows;
        this.mapper = mapper;
        this.customers = customers;
        this.outcomes = outcomes;
        this.queue = queue;
        this.events = events;
        this.perRow = new TransactionTemplate(transactionManager);
        this.perRow.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Override
    public String type() {
        return ImportTasks.APPLY;
    }

    @Override
    public void handle(TaskContext context) {
        ImportJob job = jobs.findById(context.uuid(ImportTasks.JOB_ID)).orElse(null);
        if (job == null || job.getStatus() != ImportStatus.APPLYING) {
            return;
        }
        if (!outcomes.importerAllowed(job)) {
            outcomes.fail(job, RejectionReason.IMPORTER_NOT_ALLOWED);
            return;
        }
        UUID importer = job.getCreatedBy();
        for (UUID rowId : rows.findIdsToImport(job.getId(), Limit.of(BATCH_SIZE))) {
            ActorContext.runAs(Actor.agencyUser(importer), () -> importRowOrMarkFailed(rowId, importer));
        }
        if (rows.findIdsToImport(job.getId(), Limit.of(1)).isEmpty()) {
            finish(job);
        } else {
            queue.enqueue(ImportTasks.APPLY, ImportTasks.payload(job));
        }
    }

    @Override
    public void onFailedForGood(TaskContext context) {
        jobs.findById(context.uuid(ImportTasks.JOB_ID))
                .filter(job -> job.getStatus() == ImportStatus.APPLYING)
                .ifPresent(job -> outcomes.fail(job, RejectionReason.APPLY_FAILED));
    }

    /**
     * Une erreur propre a la ligne la passe en ERROR, sans bloquer les suivantes. Une erreur passagere (base
     * indisponible, ecriture concurrente) remonte : la tache est rejouee.
     */
    private void importRowOrMarkFailed(UUID rowId, UUID importer) {
        try {
            importRow(rowId, importer);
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

    private void importRow(UUID rowId, UUID importer) {
        List<RowIssue> refused = perRow.execute(status -> {
            ImportRow row = rows.findById(rowId).orElse(null);
            if (row == null || !row.isToImport() || row.getRowValues() == null) {
                return List.<RowIssue>of();
            }
            CustomerRowMapper.Prepared prepared = mapper.prepare(row.getRowValues(), importer, new ArrayList<>());
            if (!prepared.errors().isEmpty()) {
                return prepared.errors();
            }
            return switch (customers.create(prepared.customer(), row.isForce())) {
                case CustomerImportApi.Created created -> {
                    row.imported(created.id());
                    yield List.<RowIssue>of();
                }
                case CustomerImportApi.Duplicate duplicate -> {
                    status.setRollbackOnly();
                    yield List.of(new RowIssue(null, POSSIBLE_DUPLICATE));
                }
                case CustomerImportApi.Rejected rejected -> {
                    status.setRollbackOnly();
                    yield rejected.errors().stream()
                            .map(error -> new RowIssue(fieldName(error.field()), error.code()))
                            .toList();
                }
            };
        });
        if (!refused.isEmpty()) {
            // Transaction a part : celle de la creation a ete annulee
            markFailed(rowId, refused);
        }
    }

    private static String fieldName(String crmField) {
        CustomerImportField field = CustomerRowMapper.fieldOf(crmField);
        return field == null ? null : field.name();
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
