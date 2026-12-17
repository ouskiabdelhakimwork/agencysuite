package ma.agencysuite.files.application;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.SequenceInputStream;
import java.io.UncheckedIOException;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;
import ma.agencysuite.files.FileWorkspaceType;
import ma.agencysuite.files.application.ContentTypeDetector.Detection;
import ma.agencysuite.files.application.FilesException.LengthRequired;
import ma.agencysuite.files.application.FilesException.NotFound;
import ma.agencysuite.files.application.FilesException.QuotaExceeded;
import ma.agencysuite.files.application.FilesException.TooLarge;
import ma.agencysuite.files.domain.FileStatus;
import ma.agencysuite.files.domain.FileStorageUsage;
import ma.agencysuite.files.domain.Folder;
import ma.agencysuite.files.domain.StoredFile;
import ma.agencysuite.files.infrastructure.FileStorageUsageRepository;
import ma.agencysuite.files.infrastructure.FilesConstraints;
import ma.agencysuite.files.infrastructure.FilesProperties;
import ma.agencysuite.files.infrastructure.StoredFileRepository;
import ma.agencysuite.shared.audit.AuditableEvent;
import ma.agencysuite.shared.crypto.EncryptedObjectStore;
import ma.agencysuite.shared.document.FileNames;
import ma.agencysuite.shared.tenant.AgencyId;
import ma.agencysuite.shared.tenant.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Depot d'un fichier dans un dossier (US-1001) : le corps de la requete va <b>directement au chiffrement</b>, puis au
 * stockage, sans jamais toucher le disque en clair (le multipart de Spring ecrit les gros fichiers en clair dans un
 * dossier temporaire : c'est pourquoi le depot est un corps brut). Seul un debut borne du contenu (64 Kio, jusqu'a
 * 256 Kio pour un document Office) est garde en memoire, pour detecter le type.
 *
 * <p><b>Controles, dans cet ordre, avant tout envoi au stockage</b> : nom (1 a 255 caracteres, sans controle ni
 * separateur) ; {@code Content-Length} present et au plus la limite (413) ; droits (dossier visible, {@code identity.read}
 * si sensible, fiche non archivee), <b>avant de lire le corps</b> ; type detecte <b>sur le contenu</b>, dans la liste
 * blanche, avec une extension coherente ({@link FileTypePolicy}, 415) ; quota du palier ({@link StorageQuota}, 413).
 * Le flux est aussi compte pendant la lecture ({@link DeclaredLengthInputStream}) : jamais un octet non compte.
 *
 * <p><b>Deroule</b>, pour n'avoir jamais d'objet sans fiche ni de fiche sans objet :
 * <ol>
 *   <li>transaction 1 : fiche {@code UPLOADING} et reservation de la taille dans le compteur d'espace, <b>sous verrou
 *       de ligne</b> (deux depots simultanes ne depassent pas le quota ensemble) ;</li>
 *   <li>hors transaction : envoi chiffre sous {@code agencies/<agence>/files/<id>}, avec le SHA-256 calcule au passage ;</li>
 *   <li>transaction 2 : fiche {@code PENDING}, tache {@code FILE_SCAN}, audit {@code FILE_UPLOADED} ;</li>
 *   <li>echec de l'etape 2 ou 3 : suppression de l'objet, puis de la fiche, et liberation de la reservation
 *       ({@link #abandon}). Si ce nettoyage echoue aussi (base coupee, instance arretee), la fiche {@code UPLOADING}
 *       restante sera nettoyee par la tache periodique (lot 2b).</li>
 * </ol>
 *
 * <p>Jamais de nom de fichier ni de contenu dans les journaux.
 */
@Service
public class FileUploads {

    private static final Logger LOG = LoggerFactory.getLogger(FileUploads.class);

    static final String AUDIT_ENTITY = "FILE";
    static final String FILE_UPLOADED = "FILE_UPLOADED";

    private final FileAccess access;
    private final StoredFileRepository files;
    private final FileStorageUsageRepository usages;
    private final ContentTypeDetector detector;
    private final EncryptedObjectStore store;
    private final StorageQuota quota;
    private final FileScans scans;
    private final FilesProperties properties;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate required;
    private final TransactionTemplate readOnly;
    private final TransactionTemplate alwaysNew;

    FileUploads(FileAccess access, StoredFileRepository files, FileStorageUsageRepository usages,
            ContentTypeDetector detector, EncryptedObjectStore store, StorageQuota quota, FileScans scans,
            FilesProperties properties, ApplicationEventPublisher events,
            PlatformTransactionManager transactionManager) {
        this.access = access;
        this.files = files;
        this.usages = usages;
        this.detector = detector;
        this.store = store;
        this.quota = quota;
        this.scans = scans;
        this.properties = properties;
        this.events = events;
        this.required = new TransactionTemplate(transactionManager);
        this.readOnly = new TransactionTemplate(transactionManager);
        this.readOnly.setReadOnly(true);
        this.alwaysNew = new TransactionTemplate(transactionManager);
        this.alwaysNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** Reservation faite par la transaction 1 : la fiche {@code UPLOADING} et le type de l'espace (pour l'audit). */
    private record Reservation(StoredFile file, FileWorkspaceType workspaceType) {
    }

    /**
     * Depose un fichier et rend sa fiche ({@code PENDING}, analyse planifiee).
     *
     * @param nameHeader valeur de l'en-tete {@code X-File-Name} (RFC 5987)
     * @param contentLength valeur de {@code Content-Length}, ou un nombre negatif si l'en-tete est absent
     * @param body flux du corps de la requete, que l'appelant ferme
     * @throws FilesException pour toute erreur metier (voir les classes imbriquees)
     */
    public StoredFile upload(UUID folderId, String nameHeader, long contentLength, InputStream body) {
        TenantContext.requireAgency();
        String name = FileNames.normalize(FileNames.fromHeader(nameHeader));
        if (contentLength < 0) {
            throw new LengthRequired();
        }
        long maxBytes = properties.maxFileSize().toBytes();
        if (contentLength > maxBytes) {
            throw new TooLarge(maxBytes);
        }
        // Droits d'abord : on ne lit pas le corps d'une requete qui sera refusee
        readOnly.executeWithoutResult(s -> access.requireWritable(access.visibleFolder(folderId)));

        DeclaredLengthInputStream counted = new DeclaredLengthInputStream(body, contentLength, maxBytes);
        Detection detection;
        try {
            detection = detector.detect(counted, contentLength);
        } catch (IOException e) {
            throw new UncheckedIOException("Lecture du corps de la requete impossible", e);
        }
        String contentType = FileTypePolicy.check(detection.mediaType(), name);

        Reservation reservation;
        try {
            reservation = required.execute(s -> reserve(folderId, name, contentType, contentLength));
        } catch (DataIntegrityViolationException e) {
            if (FilesConstraints.isFolderReference(e)) {
                // Le dossier a ete supprime entre la verification et l'ecriture de la fiche
                throw new NotFound();
            }
            throw e;
        }
        UUID fileId = reservation.file().getId();
        try {
            String sha256 = sendToStorage(reservation.file(), detection.head(), counted);
            return required.execute(s -> finish(fileId, reservation.workspaceType(), sha256));
        } catch (RuntimeException e) {
            abandon(fileId);
            throw translated(e);
        }
    }

    // ---- etape 1 : fiche UPLOADING et reservation d'espace

    private Reservation reserve(UUID folderId, String name, String contentType, long size) {
        Folder folder = access.visibleFolder(folderId);
        access.requireWritable(folder);
        AgencyId agency = TenantContext.requireAgency();
        FileStorageUsage usage = lockedUsage();
        if (!usage.tryReserve(size, quota.bytesFor(agency))) {
            throw new QuotaExceeded();
        }
        StoredFile file = files.save(StoredFile.uploading(folderId, name, contentType, size, folder.isSensitive()));
        return new Reservation(file, folder.getWorkspaceType());
    }

    /**
     * Compteur d'espace de l'agence, verrouille jusqu'a la fin de la transaction. Premier depot de l'agence : la ligne
     * est creee dans une transaction courte a part ; si un autre depot simultane la cree en meme temps, l'index
     * unique ne laisse passer qu'un des deux et celui-ci relit la ligne du gagnant.
     */
    private FileStorageUsage lockedUsage() {
        return usages.lockForUpdate().orElseGet(() -> {
            try {
                alwaysNew.executeWithoutResult(s -> usages.saveAndFlush(FileStorageUsage.empty()));
            } catch (DataIntegrityViolationException e) {
                if (!FilesConstraints.isUsageAlreadyCreated(e)) {
                    throw e;
                }
            }
            return usages.lockForUpdate()
                    .orElseThrow(() -> new IllegalStateException("Compteur d'espace introuvable apres sa creation"));
        });
    }

    // ---- etape 2 : envoi chiffre, hors transaction

    /**
     * Envoie le debut deja lu puis le reste du corps, chiffres, et rend le SHA-256 du contenu en clair (hexadecimal),
     * calcule au passage.
     */
    private String sendToStorage(StoredFile file, byte[] head, InputStream remaining) {
        MessageDigest sha256 = newSha256();
        InputStream whole = new DigestInputStream(
                new SequenceInputStream(new ByteArrayInputStream(head), remaining), sha256);
        store.put(file.getStorageKey(), whole, file.getSize());
        return HexFormat.of().formatHex(sha256.digest());
    }

    // ---- etape 3 : fiche PENDING, tache d'analyse, audit

    private StoredFile finish(UUID fileId, FileWorkspaceType workspaceType, String sha256) {
        StoredFile file = files.findById(fileId)
                .orElseThrow(() -> new IllegalStateException("Fiche de depot introuvable"));
        file.markStored(sha256);
        scans.schedule(file);
        events.publishEvent(new AuditableEvent(TenantContext.requireAgency(), FILE_UPLOADED, AUDIT_ENTITY,
                fileId.toString(), Map.of("workspaceType", workspaceType.name(), "contentType", file.getContentType())));
        return file;
    }

    // ---- etape 4 : nettoyage apres un echec

    /**
     * Defait un depot qui a echoue : objet supprime, puis fiche supprimee et reservation liberee. N'agit que sur une
     * fiche encore {@code UPLOADING} (si la transaction 3 etait en fait validee, rien n'est touche). L'objet est supprime
     * <b>avant</b> la fiche : jamais d'objet sans fiche ; si la suppression de l'objet echoue, la fiche reste {@code UPLOADING}
     * pour le nettoyage periodique. Ne leve jamais d'exception (l'erreur d'origine est celle que l'appelant relance).
     */
    private void abandon(UUID fileId) {
        try {
            StoredFile pending = readOnly.execute(s -> files.findById(fileId).orElse(null));
            if (pending == null || pending.getStatus() != FileStatus.UPLOADING) {
                return;
            }
            store.delete(pending.getStorageKey());
            required.executeWithoutResult(s -> files.findById(fileId)
                    .filter(file -> file.getStatus() == FileStatus.UPLOADING)
                    .ifPresent(file -> {
                        usages.lockForUpdate().ifPresent(usage -> usage.release(file.getSize()));
                        files.delete(file);
                    }));
        } catch (RuntimeException e) {
            LOG.error("Nettoyage d'un depot echoue, la fiche UPLOADING restera pour le nettoyage periodique : "
                    + "fichier={}, exception={}", fileId, e.getClass().getSimpleName());
        }
    }

    // ---- erreurs

    private static MessageDigest newSha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 indisponible", e);
        }
    }

    /**
     * Le client S3 et le chiffrement enveloppent les erreurs de lecture du corps : une erreur metier de ce module (par
     * exemple {@link TooLarge} levee par {@link DeclaredLengthInputStream}) est retrouvee dans la chaine des causes et
     * rendue telle quelle ; toute autre erreur reste une erreur imprevue.
     */
    private static RuntimeException translated(RuntimeException error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof FilesException business) {
                return business;
            }
        }
        return error;
    }
}
