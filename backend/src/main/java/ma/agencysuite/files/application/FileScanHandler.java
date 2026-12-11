package ma.agencysuite.files.application;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.time.Clock;
import java.util.Map;
import ma.agencysuite.files.domain.FileStatus;
import ma.agencysuite.files.domain.FileStorageUsage;
import ma.agencysuite.files.domain.StoredFile;
import ma.agencysuite.files.infrastructure.FileStorageUsageRepository;
import ma.agencysuite.files.infrastructure.StoredFileRepository;
import ma.agencysuite.shared.antivirus.AntivirusUnavailableException;
import ma.agencysuite.shared.antivirus.ScanResult;
import ma.agencysuite.shared.antivirus.VirusScanner;
import ma.agencysuite.shared.audit.AuditableEvent;
import ma.agencysuite.shared.crypto.EncryptedObjectStore;
import ma.agencysuite.shared.storage.ObjectNotFoundException;
import ma.agencysuite.shared.tasks.TaskContext;
import ma.agencysuite.shared.tasks.TaskFailedException;
import ma.agencysuite.shared.tasks.TaskHandler;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/**
 * Tache {@code FILE_SCAN} : analyse antivirus d'un fichier ({@code PENDING}), etape 6, ADR-12. S'execute, comme toute
 * tache, dans le perimetre de l'agence du fichier, avec l'acteur systeme, dans sa propre transaction (qui porte aussi
 * le passage de la tache a {@code DONE}).
 *
 * <p>Le contenu est lu <b>dechiffre, en flux</b>, directement vers l'antivirus : jamais en entier en memoire, jamais sur
 * disque.
 * <ul>
 *   <li><b>Sain</b> &rarr; {@code CLEAN}, date d'analyse.</li>
 *   <li><b>Infecte</b> &rarr; {@code INFECTED}, signature conservee, <b>contenu efface du stockage</b>, espace libere,
 *       audit {@code FILE_INFECTED}. La fiche reste visible avec le motif. L'effacement du contenu est la derniere
 *       operation avant la validation : s'il echoue, tout est annule et la tache reprend. Si la validation echoue
 *       apres l'effacement (cas tres rare), la reprise ne retrouve plus le contenu : la tache echoue jusqu'a
 *       {@code SCAN_FAILED}, le fichier reste en quarantaine, jamais telechargeable.</li>
 *   <li><b>Antivirus indisponible</b> (ou contenu illisible) &rarr; echec de la tache avec un code, reprise selon la file.
 *       Apres la derniere tentative, {@link #onFailedForGood} passe le fichier en {@code SCAN_FAILED}.</li>
 * </ul>
 *
 * <p><b>Rejouable sans effet double</b> : un fichier qui n'est plus {@code PENDING} (deja analyse, ou fiche disparue)
 * est ignore, la tache se termine sans rien faire. Les codes d'echec ne contiennent ni nom de fichier ni message
 * d'exception.
 */
@Component
class FileScanHandler implements TaskHandler {

    static final String AUDIT_ENTITY = "FILE";
    static final String FILE_INFECTED = "FILE_INFECTED";

    private final StoredFileRepository files;
    private final FileStorageUsageRepository usages;
    private final EncryptedObjectStore store;
    private final VirusScanner scanner;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    FileScanHandler(StoredFileRepository files, FileStorageUsageRepository usages, EncryptedObjectStore store,
            VirusScanner scanner, ApplicationEventPublisher events, Clock clock) {
        this.files = files;
        this.usages = usages;
        this.store = store;
        this.scanner = scanner;
        this.events = events;
        this.clock = clock;
    }

    @Override
    public String type() {
        return FileScans.TASK_TYPE;
    }

    @Override
    public void handle(TaskContext context) {
        StoredFile file = files.findById(context.uuid("fileId")).orElse(null);
        // Un fichier a la corbeille n'est pas analyse (lot 2b) : s'il est restaure alors qu'il est encore PENDING, la
        // restauration enregistre une nouvelle tache. Un fichier deja analyse ou disparu est ignore (rejouable).
        if (file == null || file.isDeleted() || file.getStatus() != FileStatus.PENDING) {
            return;
        }
        switch (scan(file)) {
            case ScanResult.Clean clean -> file.markClean(clock.instant());
            case ScanResult.Infected infected -> quarantineForGood(context, file, infected.signature());
        }
    }

    /** Dernier echec : le fichier n'a jamais ete analyse, il reste en quarantaine et sa fiche le dit. */
    @Override
    public void onFailedForGood(TaskContext context) {
        files.findById(context.uuid("fileId"))
                .filter(file -> file.getStatus() == FileStatus.PENDING)
                .ifPresent(StoredFile::markScanFailed);
    }

    private ScanResult scan(StoredFile file) {
        try (InputStream content = store.get(file.getStorageKey())) {
            return scanner.scan(content);
        } catch (AntivirusUnavailableException e) {
            throw new TaskFailedException(e.code(), e);
        } catch (ObjectNotFoundException e) {
            throw new TaskFailedException("OBJECT_MISSING", e);
        } catch (IOException | UncheckedIOException e) {
            // Contenu illisible : stockage coupe, contenu altere ou tronque (jamais declare sain)
            throw new TaskFailedException("OBJECT_UNREADABLE", e);
        }
    }

    private void quarantineForGood(TaskContext context, StoredFile file, String signature) {
        FileStorageUsage usage = usages.lockForUpdate()
                .orElseThrow(() -> new IllegalStateException("Compteur d'espace absent pour un fichier stocke"));
        file.markInfected(signature, clock.instant());
        usage.release(file.getSize());
        events.publishEvent(new AuditableEvent(context.agencyId(), FILE_INFECTED, AUDIT_ENTITY,
                file.getId().toString(), Map.of("signature", signature)));
        // Dernier geste avant la validation : voir la Javadoc de la classe
        store.delete(file.getStorageKey());
    }
}
