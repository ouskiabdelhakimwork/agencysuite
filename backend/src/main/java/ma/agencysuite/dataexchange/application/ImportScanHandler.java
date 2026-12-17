package ma.agencysuite.dataexchange.application;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Map;
import ma.agencysuite.dataexchange.domain.ImportJob;
import ma.agencysuite.dataexchange.domain.ImportStatus;
import ma.agencysuite.dataexchange.domain.RejectionReason;
import ma.agencysuite.dataexchange.infrastructure.ImportJobRepository;
import ma.agencysuite.shared.antivirus.AntivirusUnavailableException;
import ma.agencysuite.shared.antivirus.ScanResult;
import ma.agencysuite.shared.antivirus.VirusScanner;
import ma.agencysuite.shared.crypto.EncryptedObjectStore;
import ma.agencysuite.shared.storage.ObjectNotFoundException;
import ma.agencysuite.shared.tasks.TaskContext;
import ma.agencysuite.shared.tasks.TaskFailedException;
import ma.agencysuite.shared.tasks.TaskHandler;
import ma.agencysuite.shared.tasks.TaskQueue;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/**
 * Antivirus avant toute lecture. Infecte : refus, fichier efface. Antivirus indisponible : l'import reste
 * {@code SCANNING} et la tache est rejouee (ferme par defaut).
 */
@Component
class ImportScanHandler implements TaskHandler {

    private final ImportJobRepository jobs;
    private final EncryptedObjectStore store;
    private final VirusScanner scanner;
    private final TaskQueue queue;
    private final ApplicationEventPublisher events;

    ImportScanHandler(ImportJobRepository jobs, EncryptedObjectStore store, VirusScanner scanner, TaskQueue queue,
            ApplicationEventPublisher events) {
        this.jobs = jobs;
        this.store = store;
        this.scanner = scanner;
        this.queue = queue;
        this.events = events;
    }

    @Override
    public String type() {
        return ImportTasks.SCAN;
    }

    @Override
    public void handle(TaskContext context) {
        ImportJob job = jobs.findById(context.uuid(ImportTasks.JOB_ID)).orElse(null);
        if (job == null || job.getStatus() != ImportStatus.SCANNING) {
            return;
        }
        switch (scan(job)) {
            case ScanResult.Clean clean -> {
                job.scanned();
                queue.enqueue(ImportTasks.ANALYZE, ImportTasks.payload(job));
            }
            case ScanResult.Infected infected -> {
                job.reject(RejectionReason.INFECTED);
                events.publishEvent(ImportTasks.audit("IMPORT_REJECTED", job,
                        Map.of("reason", RejectionReason.INFECTED.code(), "signature", infected.signature())));
                // Dernier geste avant la validation : un echec annule tout et la tache reprend
                store.delete(job.getStorageKey());
            }
        }
    }

    @Override
    public void onFailedForGood(TaskContext context) {
        jobs.findById(context.uuid(ImportTasks.JOB_ID))
                .filter(job -> job.getStatus() == ImportStatus.SCANNING)
                .ifPresent(job -> {
                    job.fail(RejectionReason.SCAN_FAILED);
                    store.delete(job.getStorageKey());
                });
    }

    private ScanResult scan(ImportJob job) {
        try (InputStream content = store.get(job.getStorageKey())) {
            return scanner.scan(content);
        } catch (AntivirusUnavailableException e) {
            throw new TaskFailedException(e.code(), e);
        } catch (ObjectNotFoundException e) {
            throw new TaskFailedException("OBJECT_MISSING", e);
        } catch (IOException | UncheckedIOException e) {
            throw new TaskFailedException("OBJECT_UNREADABLE", e);
        }
    }
}
