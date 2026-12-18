package ma.agencysuite.dataexchange.application;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;
import ma.agencysuite.dataexchange.domain.ImportEntityType;
import ma.agencysuite.dataexchange.domain.ImportField;
import ma.agencysuite.dataexchange.domain.ImportFormat;
import ma.agencysuite.dataexchange.domain.ImportJob;
import ma.agencysuite.dataexchange.domain.ImportStatus;
import ma.agencysuite.dataexchange.domain.RejectionReason;
import ma.agencysuite.dataexchange.infrastructure.FormatDetector;
import ma.agencysuite.dataexchange.infrastructure.ImportJobRepository;
import ma.agencysuite.dataexchange.infrastructure.ImportProperties;
import ma.agencysuite.dataexchange.infrastructure.RejectedContentException;
import ma.agencysuite.shared.crypto.EncryptedObjectStore;
import ma.agencysuite.shared.document.FileNames;
import ma.agencysuite.shared.security.PermissionCode;
import ma.agencysuite.shared.security.UserContext;
import ma.agencysuite.shared.tasks.TaskQueue;
import ma.agencysuite.shared.tenant.AgencyId;
import ma.agencysuite.shared.tenant.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Depot d'un fichier a importer. Le fichier (5 Mio au plus) reste en memoire, n'est jamais ecrit en clair sur le
 * disque, et part chiffre avec la cle de l'agence, hors quota.
 *
 * <p>La purge est programmee <b>avant</b> l'envoi, dans la transaction qui cree la fiche : aucun fichier ne peut
 * rester sans echeance, meme si l'instance s'arrete pendant le depot.
 */
@Service
public class ImportUploads {

    public static final int MAX_BYTES = 5 * 1024 * 1024;

    private static final Logger LOG = LoggerFactory.getLogger(ImportUploads.class);

    private final FormatDetector detector;
    private final ImportJobRepository jobs;
    private final EncryptedObjectStore store;
    private final TaskQueue queue;
    private final ImportProperties properties;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final TransactionTemplate transaction;
    private final ImportFiles files;

    ImportUploads(FormatDetector detector, ImportJobRepository jobs, EncryptedObjectStore store, TaskQueue queue,
            ImportProperties properties, ApplicationEventPublisher events, Clock clock,
            PlatformTransactionManager transactionManager, ImportFiles files) {
        this.files = files;
        this.detector = detector;
        this.jobs = jobs;
        this.store = store;
        this.queue = queue;
        this.properties = properties;
        this.events = events;
        this.clock = clock;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    /**
     * @param nameHeader valeur de l'en-tete {@code X-File-Name} (RFC 5987)
     * @param contentLength valeur de {@code Content-Length}, ou un nombre negatif si l'en-tete est absent
     * @param body flux du corps de la requete, que l'appelant ferme
     */
    public ImportJob upload(ImportEntityType entityType, String nameHeader, long contentLength, InputStream body) {
        AgencyId agency = TenantContext.requireAgency();
        requirePermission(entityType.writePermission());
        requireIdentityRead(entityType);
        String name = FileNames.normalize(FileNames.fromHeader(nameHeader));
        if (contentLength < 0) {
            throw new ImportException.LengthRequired();
        }
        if (contentLength > MAX_BYTES) {
            throw new ImportException.TooLarge(MAX_BYTES);
        }
        byte[] content = read(body, contentLength);
        ImportFormat format = detect(content);
        requireMatchingExtension(format, name);
        String sha256 = sha256(content);

        ImportJob created = transaction.execute(s -> {
            ImportJob job = jobs.save(ImportJob.uploaded(agency, entityType, format, name, content.length, sha256,
                    clock.instant().plus(properties.retention()).truncatedTo(ChronoUnit.MICROS)));
            queue.enqueueAt(ImportTasks.PURGE, ImportTasks.payload(job), ImportTasks.PURGE_MAX_ATTEMPTS,
                    job.getExpiresAt());
            return job;
        });
        try {
            store.put(created.getStorageKey(), new ByteArrayInputStream(content), content.length);
            return transaction.execute(s -> finish(created.getId()));
        } catch (RuntimeException e) {
            abandon(created);
            throw e;
        }
    }

    /**
     * Un type qui a des champs d'identite (les voyageurs) ne s'importe qu'avec {@code identity.read}, en plus de
     * {@code data.import} : refuse des le depot (RG-14).
     */
    private static void requireIdentityRead(ImportEntityType entityType) {
        if (entityType.fields().stream().anyMatch(ImportField::identity)) {
            requirePermission(PermissionCode.IDENTITY_READ);
        }
    }

    /** Droit d'ecriture de la fiche importee (mêmes regles que la saisie) : refuse des le depot. */
    private static void requirePermission(PermissionCode permission) {
        if (!UserContext.require().has(permission)) {
            throw new ImportException.PermissionRequired(permission);
        }
    }

    private ImportJob finish(UUID jobId) {
        ImportJob job = jobs.findById(jobId).orElseThrow(ImportException.NotFound::new);
        if (job.getStatus() != ImportStatus.UPLOADED) {
            // Abandonne pendant l'envoi : l'objet vient d'etre ecrit, il repart
            files.deleteAfterCommit(job);
            return job;
        }
        job.stored();
        queue.enqueue(ImportTasks.SCAN, ImportTasks.payload(job), properties.scanMaxAttempts());
        events.publishEvent(ImportTasks.audit("IMPORT_STARTED", job, Map.of("format", job.getFormat().name())));
        return jobs.saveAndFlush(job);
    }

    /** Defait un depot echoue. Ne leve jamais : l'erreur d'origine est celle que l'appelant relance. */
    private void abandon(ImportJob job) {
        try {
            store.delete(job.getStorageKey());
            transaction.executeWithoutResult(s -> jobs.findById(job.getId())
                    .filter(found -> found.getStatus() == ImportStatus.UPLOADED)
                    .ifPresent(jobs::delete));
        } catch (RuntimeException e) {
            LOG.error("Nettoyage d'un depot d'import echoue, la purge s'en chargera : import={}, exception={}",
                    job.getId(), e.getClass().getSimpleName());
        }
    }

    private ImportFormat detect(byte[] content) {
        try {
            return detector.detect(content);
        } catch (RejectedContentException e) {
            throw new ImportException.Rejected(e.getReason());
        }
    }

    /** Meme regle que pour les documents : l'extension du nom doit correspondre au contenu reconnu. */
    private static void requireMatchingExtension(ImportFormat format, String name) {
        String expected = switch (format) {
            case XLSX -> "xlsx";
            case CSV -> "csv";
        };
        if (!expected.equals(FileNames.extension(name))) {
            throw new ImportException.Rejected(RejectionReason.EXTENSION_MISMATCH);
        }
    }

    private static byte[] read(InputStream body, long contentLength) {
        try {
            byte[] content = body.readNBytes((int) contentLength + 1);
            if (content.length != contentLength) {
                throw new IOException("Taille du corps differente de Content-Length");
            }
            return content;
        } catch (IOException e) {
            throw new UncheckedIOException("Lecture du corps de la requete impossible", e);
        }
    }

    private static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 indisponible", e);
        }
    }
}
