package ma.agencysuite.dataexchange.application;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import ma.agencysuite.dataexchange.domain.ImportJob;
import ma.agencysuite.shared.crypto.EncryptedObjectStore;
import ma.agencysuite.shared.storage.ObjectNotFoundException;
import ma.agencysuite.shared.tasks.TaskFailedException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Le fichier chiffre d'un import : lecture par les taches, effacement. */
@Component
class ImportFiles {

    private static final Logger LOG = LoggerFactory.getLogger(ImportFiles.class);

    private final EncryptedObjectStore store;

    ImportFiles(EncryptedObjectStore store) {
        this.store = store;
    }

    byte[] read(ImportJob job) {
        try (InputStream in = store.get(job.getStorageKey())) {
            return in.readAllBytes();
        } catch (ObjectNotFoundException e) {
            throw new TaskFailedException("OBJECT_MISSING", e);
        } catch (IOException | UncheckedIOException e) {
            throw new TaskFailedException("OBJECT_UNREADABLE", e);
        }
    }

    /**
     * Efface le fichier une fois la transaction en cours validee : un echec de la validation laisse le fichier, et la
     * tache reprend. Une suppression qui echoue est reprise par la purge programmee.
     */
    void deleteAfterCommit(ImportJob job) {
        String key = job.getStorageKey();
        var jobId = job.getId();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                try {
                    store.delete(key);
                } catch (RuntimeException e) {
                    LOG.error("Fichier d'un import non efface, la purge s'en chargera : import={}, exception={}", jobId,
                            e.getClass().getSimpleName());
                }
            }
        });
    }
}
