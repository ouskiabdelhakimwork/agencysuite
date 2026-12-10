package ma.agencysuite.files.application;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Map;
import java.util.UUID;
import ma.agencysuite.files.application.FilesException.Infected;
import ma.agencysuite.files.application.FilesException.Quarantined;
import ma.agencysuite.files.domain.FileStatus;
import ma.agencysuite.files.domain.StoredFile;
import ma.agencysuite.shared.audit.AuditableEvent;
import ma.agencysuite.shared.crypto.EncryptedObjectStore;
import ma.agencysuite.shared.tenant.TenantContext;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Telechargement d'un fichier : seulement s'il est {@code CLEAN} et hors corbeille, avec {@code identity.read} s'il est
 * sensible (sinon 404). Un fichier en quarantaine ({@code PENDING}, {@code SCAN_FAILED}) ou infecte n'est
 * <b>jamais</b> telechargeable (409).
 *
 * <p>Chaque telechargement est inscrit au journal d'audit ({@code FILE_DOWNLOADED}, identifiant du fichier, sans son
 * nom), dans une courte transaction qui precede l'envoi ; le flux, lui, se lit <b>hors transaction</b> (aucune
 * connexion a la base n'est retenue pendant un telechargement lent). Le contenu est dechiffre en flux : si le contenu
 * stocke est altere, la lecture echoue en cours de route ; c'est a l'appelant de couper la connexion (voir le
 * controleur).
 */
@Service
public class FileDownloads {

    static final String FILE_DOWNLOADED = "FILE_DOWNLOADED";

    /**
     * Un fichier pret a etre envoye. {@code content} est a fermer par l'appelant.
     *
     * @param size taille du contenu en clair, en octets (valeur de {@code Content-Length})
     */
    public record FileContent(UUID id, String name, String contentType, long size, InputStream content) {
    }

    private final FileAccess access;
    private final EncryptedObjectStore store;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate required;

    FileDownloads(FileAccess access, EncryptedObjectStore store, ApplicationEventPublisher events,
            PlatformTransactionManager transactionManager) {
        this.access = access;
        this.store = store;
        this.events = events;
        this.required = new TransactionTemplate(transactionManager);
    }

    /**
     * Autorise le telechargement, l'inscrit a l'audit, puis ouvre le contenu dechiffre.
     *
     * @throws FilesException.NotFound si le fichier est inconnu, supprime, sensible sans {@code identity.read}
     * @throws Quarantined si l'analyse n'est pas terminee ou a echoue
     * @throws Infected si le fichier est infecte
     * @throws UncheckedIOException si le contenu stocke est illisible des l'ouverture (erreur serveur, 500)
     */
    public FileContent open(UUID fileId) {
        StoredFile file = required.execute(s -> authorize(fileId));
        try {
            InputStream content = store.get(file.getStorageKey());
            return new FileContent(file.getId(), file.getName(), file.getContentType(), file.getSize(), content);
        } catch (IOException e) {
            throw new UncheckedIOException("Contenu illisible", e);
        }
    }

    private StoredFile authorize(UUID fileId) {
        StoredFile file = access.visibleFile(fileId);
        if (file.getStatus() == FileStatus.INFECTED) {
            throw new Infected();
        }
        if (!file.getStatus().isDownloadable()) {
            throw new Quarantined();
        }
        events.publishEvent(new AuditableEvent(TenantContext.requireAgency(), FILE_DOWNLOADED, FileUploads.AUDIT_ENTITY,
                file.getId().toString(), Map.of()));
        return file;
    }
}
