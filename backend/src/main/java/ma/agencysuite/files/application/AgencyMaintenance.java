package ma.agencysuite.files.application;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;
import ma.agencysuite.files.domain.FileStatus;
import ma.agencysuite.files.domain.FileStorageUsage;
import ma.agencysuite.files.domain.StoredFile;
import ma.agencysuite.files.infrastructure.FileStorageUsageRepository;
import ma.agencysuite.files.infrastructure.FilesProperties;
import ma.agencysuite.files.infrastructure.StoredFileRepository;
import ma.agencysuite.shared.audit.AuditableEvent;
import ma.agencysuite.shared.crypto.EncryptedObjectStore;
import ma.agencysuite.shared.tenant.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Les trois travaux de maintenance des fichiers <b>d'une agence</b>, a executer dans le perimetre de cette agence
 * ({@code TenantContext.runAsAgency}) avec l'acteur systeme : jamais le perimetre plateforme. Appeles par
 * {@link FileMaintenance}, qui sait quelles agences ont du travail (fonction SQL V15).
 *
 * <p><b>Un fichier = une transaction courte</b>, et un lot borne par passage ({@code maintenance-batch-size}) : une
 * erreur sur un fichier (stockage coupe...) n'empeche pas les autres, et le verrou du compteur d'espace n'est jamais
 * tenu pendant plus d'un effacement d'objet. Dans chaque transaction, ordre des verrous : <b>compteur d'espace, puis
 * fiche</b> (comme le depot), la fiche par {@code FOR UPDATE SKIP LOCKED} : deux instances ne traitent jamais le meme
 * fichier, et ce qu'une instance a deja traite est ignore (rejouable sans effet double). L'objet est efface <b>avant</b>
 * la fiche, dans la transaction : s'il echoue, tout est annule et le fichier sera retraite ; si la validation echoue
 * apres l'effacement, la reprise efface un objet deja absent (sans effet), jamais un objet sans fiche.
 *
 * <ol>
 *   <li><b>Envois interrompus</b> : fiches {@code UPLOADING} anciennes (instance arretee en cours d'envoi) &rarr; objet
 *       efface s'il existe, fiche supprimee, reservation liberee.</li>
 *   <li><b>Analyses perdues</b> : fiches {@code PENDING} anciennes, sans que la tache d'analyse puisse etre encore en
 *       vie (son age depasse sa duree maximale) &rarr; {@code SCAN_FAILED}, relancable. C'est le cas d'une tache mise en
 *       echec par la fonction SQL de prise en charge ({@code LEASE_EXPIRED}), qui n'appelle pas le rappel d'echec.</li>
 *   <li><b>Purge de la corbeille</b> : fichiers supprimes depuis plus de {@code trash-retention} &rarr; objet efface,
 *       fiche supprimee, espace libere (sauf pour un fichier infecte, dont l'espace a ete libere au verdict), audit
 *       {@code FILE_PURGED} (acteur systeme).</li>
 * </ol>
 *
 * <p>Cas ecarte, avec sa raison : un objet qui resterait apres un verdict {@code INFECTED}. Le verdict et l'effacement
 * de l'objet sont dans la <b>meme transaction</b>, l'effacement etant le dernier geste avant la validation
 * ({@code FileScanHandler}) : si l'effacement echoue, la transaction est annulee et le fichier reste {@code PENDING} ; il
 * n'existe donc aucune fiche {@code INFECTED} dont l'objet soit reste. Aucun journal ni nom de fichier n'est ecrit ici.
 */
@Component
class AgencyMaintenance {

    private static final Logger LOG = LoggerFactory.getLogger(AgencyMaintenance.class);

    /** Apres ce nombre d'echecs d'affilee dans un travail, on arrete ce travail pour cette agence (stockage coupe). */
    private static final int MAX_CONSECUTIVE_FAILURES = 3;

    static final String FILE_PURGED = "FILE_PURGED";

    /** Resultat d'un travail : fichiers traites et erreurs. */
    record Outcome(int done, int failed) {
        static final Outcome NONE = new Outcome(0, 0);
    }

    private final StoredFileRepository files;
    private final FileStorageUsageRepository usages;
    private final EncryptedObjectStore store;
    private final ApplicationEventPublisher events;
    private final FilesProperties properties;
    private final TransactionTemplate required;

    AgencyMaintenance(StoredFileRepository files, FileStorageUsageRepository usages, EncryptedObjectStore store,
            ApplicationEventPublisher events, FilesProperties properties,
            PlatformTransactionManager transactionManager) {
        this.files = files;
        this.usages = usages;
        this.store = store;
        this.events = events;
        this.properties = properties;
        this.required = new TransactionTemplate(transactionManager);
    }

    // ---- 1. envois interrompus

    /** Supprime les envois {@code UPLOADING} crees avant {@code before} (objet, fiche, reservation). */
    Outcome abandonedUploads(Instant before) {
        List<UUID> ids = files.findAbandonedUploadIds(before, PageRequest.of(0, properties.maintenanceBatchSize()));
        return forEach(ids, id -> required.execute(s -> abandonUpload(id, before)), "envois interrompus");
    }

    private boolean abandonUpload(UUID id, Instant before) {
        FileStorageUsage usage = usages.lockForUpdate().orElse(null);
        StoredFile file = files.lockSkippingLocked(id).orElse(null);
        if (file == null || file.getStatus() != FileStatus.UPLOADING || !file.getCreatedAt().isBefore(before)) {
            return false;
        }
        store.delete(file.getStorageKey());
        if (usage != null) {
            usage.release(file.getSize());
        }
        files.delete(file);
        return true;
    }

    // ---- 2. analyses perdues

    /** Passe en {@code SCAN_FAILED} les fichiers {@code PENDING} non modifies depuis {@code before}. */
    Outcome lostScans(Instant before) {
        List<UUID> ids = files.findLostScanIds(before, PageRequest.of(0, properties.maintenanceBatchSize()));
        return forEach(ids, id -> required.execute(s -> failLostScan(id, before)), "analyses perdues");
    }

    private boolean failLostScan(UUID id, Instant before) {
        StoredFile file = files.lockSkippingLocked(id).orElse(null);
        if (file == null || file.isDeleted() || file.getStatus() != FileStatus.PENDING
                || !file.getUpdatedAt().isBefore(before)) {
            return false;
        }
        file.markScanFailed();
        return true;
    }

    // ---- 3. purge de la corbeille

    /** Efface definitivement les fichiers supprimes avant {@code before}. */
    Outcome purgeTrash(Instant before) {
        List<UUID> ids = files.findPurgeableIds(before, PageRequest.of(0, properties.maintenanceBatchSize()));
        return forEach(ids, id -> required.execute(s -> purge(id, before)), "purge de la corbeille");
    }

    private boolean purge(UUID id, Instant before) {
        FileStorageUsage usage = usages.lockForUpdate().orElse(null);
        StoredFile file = files.lockSkippingLocked(id).orElse(null);
        if (file == null || !file.isDeleted() || !file.getDeletedAt().isBefore(before)) {
            return false;
        }
        store.delete(file.getStorageKey());
        // Un fichier infecte n'est plus compte : son espace a ete libere au verdict (FileScanHandler)
        if (usage != null && file.getStatus() != FileStatus.INFECTED) {
            usage.release(file.getSize());
        }
        events.publishEvent(new AuditableEvent(TenantContext.requireAgency(), FILE_PURGED, FileUploads.AUDIT_ENTITY,
                file.getId().toString(), Map.of("contentType", file.getContentType())));
        files.delete(file);
        return true;
    }

    // ---- outils

    /**
     * Traite chaque fichier dans sa propre transaction ; une erreur est comptee et journalisee (classe de l'exception
     * seulement : jamais de nom, jamais de message qui pourrait en contenir un) ; apres trois erreurs d'affilee, le travail
     * s'arrete pour cette agence.
     */
    private Outcome forEach(List<UUID> ids, Predicate<UUID> work, String label) {
        int done = 0;
        int failed = 0;
        int consecutive = 0;
        for (UUID id : ids) {
            try {
                if (work.test(id)) {
                    done++;
                }
                consecutive = 0;
            } catch (RuntimeException e) {
                failed++;
                consecutive++;
                LOG.warn("Maintenance des fichiers ({}) : echec sur un fichier, il sera retraite au prochain passage : "
                        + "agence={}, fichier={}, exception={}", label, TenantContext.requireAgency(), id,
                        e.getClass().getSimpleName());
                if (consecutive >= MAX_CONSECUTIVE_FAILURES) {
                    LOG.warn("Maintenance des fichiers ({}) : {} echecs d'affilee, travail arrete pour cette agence : "
                            + "agence={}", label, consecutive, TenantContext.requireAgency());
                    break;
                }
            }
        }
        return new Outcome(done, failed);
    }
}
