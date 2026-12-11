package ma.agencysuite.files.application;

import java.util.Map;
import java.util.UUID;
import ma.agencysuite.files.application.FilesException.NotRescannable;
import ma.agencysuite.files.domain.FileStatus;
import ma.agencysuite.files.domain.StoredFile;
import ma.agencysuite.files.infrastructure.FilesProperties;
import ma.agencysuite.shared.audit.AuditableEvent;
import ma.agencysuite.shared.tasks.TaskQueue;
import ma.agencysuite.shared.tenant.TenantContext;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Planification de l'analyse antivirus d'un fichier (tache {@code FILE_SCAN}, traitee par {@link FileScanHandler}) et
 * relance d'une analyse echouee. La tache est enregistree <b>dans la transaction de l'appelant</b> : elle existe si et
 * seulement si le fichier est enregistre.
 *
 * <p>Charge utile : l'identifiant du fichier seulement (jamais son nom). Nombre de tentatives propre a ce type de tache
 * ({@code agencysuite.files.scan-max-attempts}, 10 par defaut) : une indisponibilite de l'antivirus de plusieurs heures
 * ne doit pas mettre tous les fichiers en {@code SCAN_FAILED}.
 */
@Service
public class FileScans {

    /** Type de la tache d'analyse dans la file ({@code shared.tasks}). */
    public static final String TASK_TYPE = "FILE_SCAN";

    static final String FILE_RESCAN_REQUESTED = "FILE_RESCAN_REQUESTED";

    private final TaskQueue queue;
    private final FilesProperties properties;
    private final FileAccess access;
    private final ApplicationEventPublisher events;

    FileScans(TaskQueue queue, FilesProperties properties, FileAccess access, ApplicationEventPublisher events) {
        this.queue = queue;
        this.properties = properties;
        this.access = access;
        this.events = events;
    }

    /** Enregistre la tache d'analyse du fichier, dans la transaction en cours (obligatoire). */
    @Transactional(propagation = Propagation.MANDATORY)
    void schedule(StoredFile file) {
        queue.enqueue(TASK_TYPE, Map.of("fileId", file.getId().toString()), properties.scanMaxAttempts());
    }

    /**
     * Relance l'analyse d'un fichier dont l'analyse a echoue ({@code SCAN_FAILED} &rarr; {@code PENDING}, nouvelle
     * tache). Reservee a l'auteur du fichier ou a {@code files.manage}.
     *
     * @throws FilesException.NotFound si le fichier est inconnu ou invisible
     * @throws FilesException.PermissionRequired si l'utilisateur n'est ni l'auteur ni le gerant
     * @throws NotRescannable si le fichier n'est pas en {@code SCAN_FAILED} (409)
     */
    @Transactional
    public StoredFile rescan(UUID fileId) {
        StoredFile file = access.visibleFile(fileId);
        access.requireAuthorOrManager(file);
        if (file.getStatus() != FileStatus.SCAN_FAILED) {
            throw new NotRescannable();
        }
        file.requeueScan();
        schedule(file);
        events.publishEvent(new AuditableEvent(TenantContext.requireAgency(), FILE_RESCAN_REQUESTED,
                FileUploads.AUDIT_ENTITY, file.getId().toString(), Map.of()));
        return file;
    }
}
