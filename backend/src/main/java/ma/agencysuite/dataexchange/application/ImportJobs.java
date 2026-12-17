package ma.agencysuite.dataexchange.application;

import java.util.Map;
import java.util.UUID;
import ma.agencysuite.dataexchange.domain.ImportJob;
import ma.agencysuite.dataexchange.infrastructure.ImportJobRepository;
import ma.agencysuite.dataexchange.infrastructure.ImportRowRepository;
import ma.agencysuite.shared.crypto.EncryptedObjectStore;
import ma.agencysuite.shared.tenant.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/** Consultation et abandon des imports de l'agence courante. */
@Service
public class ImportJobs {

    public static final int MAX_PAGE_SIZE = 100;

    private static final Logger LOG = LoggerFactory.getLogger(ImportJobs.class);

    private final ImportJobRepository jobs;
    private final ImportRowRepository rows;
    private final EncryptedObjectStore store;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate transaction;

    ImportJobs(ImportJobRepository jobs, ImportRowRepository rows, EncryptedObjectStore store,
            ApplicationEventPublisher events, PlatformTransactionManager transactionManager) {
        this.jobs = jobs;
        this.rows = rows;
        this.store = store;
        this.events = events;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    @Transactional(readOnly = true)
    public ImportJob get(UUID id) {
        TenantContext.requireAgency();
        return jobs.findById(id).orElseThrow(ImportException.NotFound::new);
    }

    /** Historique, du plus recent au plus ancien. */
    @Transactional(readOnly = true)
    public Page<ImportJob> history(int page, int size) {
        TenantContext.requireAgency();
        return jobs.findAll(PageRequest.of(page, size, Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"))));
    }

    /** Abandon avant application : les valeurs sont effacees tout de suite, puis le fichier. */
    public void cancel(UUID id) {
        TenantContext.requireAgency();
        String key = transaction.execute(s -> {
            ImportJob job = jobs.findById(id).orElseThrow(ImportException.NotFound::new);
            if (!job.getStatus().isCancellable()) {
                throw new ImportException.NotCancellable();
            }
            job.cancel();
            rows.eraseValues(job.getId());
            events.publishEvent(ImportTasks.audit("IMPORT_CANCELLED", job, Map.of()));
            return job.getStorageKey();
        });
        // Apres la validation : une suppression qui echoue est reprise par la purge programmee
        try {
            store.delete(key);
        } catch (RuntimeException e) {
            LOG.error("Fichier d'un import abandonne non efface, la purge s'en chargera : import={}, exception={}",
                    id, e.getClass().getSimpleName());
        }
    }
}
