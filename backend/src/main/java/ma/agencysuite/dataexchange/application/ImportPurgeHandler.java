package ma.agencysuite.dataexchange.application;

import java.util.Map;
import ma.agencysuite.dataexchange.domain.ImportJob;
import ma.agencysuite.dataexchange.infrastructure.ImportJobRepository;
import ma.agencysuite.shared.crypto.EncryptedObjectStore;
import ma.agencysuite.shared.tasks.TaskContext;
import ma.agencysuite.shared.tasks.TaskFailedException;
import ma.agencysuite.shared.tasks.TaskHandler;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/**
 * Purge programmee a l'echeance d'un import : fichier chiffre et valeurs lues effaces, {@code EXPIRED} s'il n'a pas
 * abouti. Les compteurs restent.
 */
@Component
class ImportPurgeHandler implements TaskHandler {

    private final ImportJobRepository jobs;
    private final EncryptedObjectStore store;
    private final ApplicationEventPublisher events;

    ImportPurgeHandler(ImportJobRepository jobs, EncryptedObjectStore store, ApplicationEventPublisher events) {
        this.jobs = jobs;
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
        try {
            store.delete(job.getStorageKey());
        } catch (RuntimeException e) {
            throw new TaskFailedException("OBJECT_DELETE_FAILED", e);
        }
        if (job.expire()) {
            events.publishEvent(ImportTasks.audit("IMPORT_EXPIRED", job, Map.of()));
        }
    }
}
