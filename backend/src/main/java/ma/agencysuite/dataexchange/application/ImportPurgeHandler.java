package ma.agencysuite.dataexchange.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import ma.agencysuite.dataexchange.domain.ImportJob;
import ma.agencysuite.dataexchange.domain.ImportStatus;
import ma.agencysuite.dataexchange.infrastructure.ImportJobRepository;
import ma.agencysuite.dataexchange.infrastructure.ImportRowRepository;
import ma.agencysuite.shared.crypto.EncryptedObjectStore;
import ma.agencysuite.shared.tasks.TaskContext;
import ma.agencysuite.shared.tasks.TaskFailedException;
import ma.agencysuite.shared.tasks.TaskHandler;
import ma.agencysuite.shared.tasks.TaskQueue;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/**
 * Purge programmee a l'echeance d'un import : fichier chiffre et valeurs lues effaces, {@code EXPIRED} s'il n'a pas
 * abouti. Les compteurs restent.
 */
@Component
class ImportPurgeHandler implements TaskHandler {

    private static final Duration POSTPONEMENT = Duration.ofHours(1);
    private static final Duration MAX_POSTPONEMENT = Duration.ofDays(1);

    private final ImportJobRepository jobs;
    private final ImportRowRepository rows;
    private final EncryptedObjectStore store;
    private final ApplicationEventPublisher events;
    private final TaskQueue queue;
    private final Clock clock;

    ImportPurgeHandler(ImportJobRepository jobs, ImportRowRepository rows, EncryptedObjectStore store,
            ApplicationEventPublisher events, TaskQueue queue, Clock clock) {
        this.queue = queue;
        this.clock = clock;
        this.jobs = jobs;
        this.rows = rows;
        this.store = store;
        this.events = events;
    }

    @Override
    public String type() {
        return ImportTasks.PURGE;
    }

    @Override
    public void handle(TaskContext context) {
        ImportJob job = jobs.findById(context.uuid(ImportTasks.JOB_ID)).orElse(null);
        if (job == null) {
            return;
        }
        // Une application en cours finit d'abord : la purge revient plus tard. Au-dela du delai, l'application est
        // bloquee et la purge l'emporte.
        Instant now = clock.instant();
        if (job.getStatus() == ImportStatus.APPLYING && now.isBefore(job.getExpiresAt().plus(MAX_POSTPONEMENT))) {
            queue.enqueueAt(ImportTasks.PURGE, ImportTasks.payload(job), ImportTasks.PURGE_MAX_ATTEMPTS,
                    now.plus(POSTPONEMENT));
            return;
        }
        try {
            store.delete(job.getStorageKey());
        } catch (RuntimeException e) {
            throw new TaskFailedException("OBJECT_DELETE_FAILED", e);
        }
        rows.eraseValues(job.getId());
        if (job.expire()) {
            events.publishEvent(ImportTasks.audit("IMPORT_EXPIRED", job, Map.of()));
        }
    }
}
