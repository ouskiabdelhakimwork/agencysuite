package ma.agencysuite.files.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import ma.agencysuite.shared.persistence.AuthoredAgencyEntity;
import ma.agencysuite.shared.storage.ObjectKeys;
import ma.agencysuite.shared.tenant.TenantContext;

/**
 * Fiche d'un fichier (migration V14) : le contenu est dans le stockage objet, chiffre, sous {@link #getStorageKey()}.
 * Appartient a une agence ({@code agency_id} rempli et filtre par Hibernate, RLS en seconde barriere).
 *
 * <p><b>Etats</b> ({@link FileStatus}) : {@code UPLOADING} &rarr; {@code PENDING} (contenu stocke) &rarr;
 * {@code CLEAN} ou {@code INFECTED} (verdict), ou {@code SCAN_FAILED} (l'analyse n'a pas abouti ; la relance repasse en
 * {@code PENDING}). Les transitions interdites levent {@link IllegalStateException} : une erreur de programmation, pas
 * une erreur de l'utilisateur.
 *
 * <p>Le nom est celui affiche a l'utilisateur ; il peut contenir un nom de personne : jamais journalise, jamais dans la
 * cle d'objet (qui est faite d'identifiants). Le type est celui detecte sur le contenu.
 */
@Entity
@Table(name = "stored_file")
public class StoredFile extends AuthoredAgencyEntity {

    @Column(name = "folder_id", nullable = false)
    private UUID folderId;

    @Column(nullable = false, length = 255)
    private String name;

    @Column(name = "content_type", nullable = false, updatable = false, length = 100)
    private String contentType;

    @Column(nullable = false, updatable = false)
    private long size;

    @Column(length = 64)
    private String sha256;

    @Column(name = "storage_key", nullable = false, updatable = false, length = 300)
    private String storageKey;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private FileStatus status;

    @Column(name = "scan_signature", length = 200)
    private String scanSignature;

    @Column(name = "scanned_at")
    private Instant scannedAt;

    @Column(nullable = false)
    private boolean sensitive;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    @Column(name = "deleted_by")
    private UUID deletedBy;

    protected StoredFile() {
        // pour JPA
    }

    /**
     * Nouvelle fiche en {@code UPLOADING}, dans l'agence du perimetre courant : la cle d'objet est
     * {@code agencies/<agence>/files/<id du fichier>}.
     *
     * @param size taille exacte du contenu, en octets (annoncee par {@code Content-Length}, verifiee a l'envoi)
     * @param sensitive vrai si le dossier est sensible (le fichier l'herite)
     */
    public static StoredFile uploading(UUID folderId, String name, String contentType, long size, boolean sensitive) {
        if (size <= 0) {
            throw new IllegalArgumentException("Taille positive requise");
        }
        StoredFile file = new StoredFile();
        file.folderId = Objects.requireNonNull(folderId, "folderId");
        file.name = Objects.requireNonNull(name, "name");
        file.contentType = Objects.requireNonNull(contentType, "contentType");
        file.size = size;
        file.sensitive = sensitive;
        file.status = FileStatus.UPLOADING;
        file.storageKey = ObjectKeys.agencyKey(TenantContext.requireAgency(), "files/" + file.getId());
        return file;
    }

    /** Le contenu est entierement stocke : {@code UPLOADING} &rarr; {@code PENDING}, avec le SHA-256 du clair. */
    public void markStored(String sha256Hex) {
        requireStatus(FileStatus.UPLOADING);
        this.sha256 = Objects.requireNonNull(sha256Hex, "sha256Hex");
        this.status = FileStatus.PENDING;
    }

    /** Verdict sain : {@code PENDING} &rarr; {@code CLEAN}. */
    public void markClean(Instant now) {
        requireStatus(FileStatus.PENDING);
        this.status = FileStatus.CLEAN;
        this.scannedAt = Objects.requireNonNull(now, "now");
    }

    /** Verdict infecte : {@code PENDING} &rarr; {@code INFECTED}, avec la signature (nom technique de la menace). */
    public void markInfected(String signature, Instant now) {
        requireStatus(FileStatus.PENDING);
        this.status = FileStatus.INFECTED;
        this.scanSignature = Objects.requireNonNull(signature, "signature");
        this.scannedAt = Objects.requireNonNull(now, "now");
    }

    /** L'analyse n'a jamais abouti : {@code PENDING} &rarr; {@code SCAN_FAILED} (toujours en quarantaine). */
    public void markScanFailed() {
        requireStatus(FileStatus.PENDING);
        this.status = FileStatus.SCAN_FAILED;
    }

    /** Relance de l'analyse : {@code SCAN_FAILED} &rarr; {@code PENDING}. */
    public void requeueScan() {
        requireStatus(FileStatus.SCAN_FAILED);
        this.status = FileStatus.PENDING;
    }

    // ---- gestion : renommer, deplacer, corbeille

    /** Change le nom affiche (deja valide, et coherent avec le type detecte, par l'appelant). */
    public void rename(String newName) {
        this.name = Objects.requireNonNull(newName, "newName");
    }

    /**
     * Deplace le fichier dans {@code newFolderId}. Le fichier herite de la sensibilite du dossier d'arrivee : il le
     * devient en entrant dans un dossier sensible ; il ne peut pas en sortir (verifie par l'appelant, qui connait les
     * deux dossiers).
     */
    public void moveTo(UUID newFolderId, boolean newFolderSensitive) {
        this.folderId = Objects.requireNonNull(newFolderId, "newFolderId");
        this.sensitive = newFolderSensitive;
    }

    /** Le dossier du fichier entre dans une arborescence sensible : le fichier le devient (sans retour). */
    public void markSensitive() {
        this.sensitive = true;
    }

    /**
     * Met le fichier a la corbeille (suppression douce) : il disparait des listes et n'est plus telechargeable ni
     * analysable ; son contenu reste stocke et compte dans le quota jusqu'a la purge.
     */
    public void moveToTrash(Instant now, UUID deletedBy) {
        if (status == FileStatus.UPLOADING || isDeleted()) {
            throw new IllegalStateException("Mise a la corbeille impossible depuis cet etat");
        }
        this.deletedAt = Objects.requireNonNull(now, "now");
        this.deletedBy = deletedBy;
    }

    /** Sort le fichier de la corbeille (le dossier et le nom sont ceux que l'appelant a decides). */
    public void restore() {
        if (!isDeleted()) {
            throw new IllegalStateException("Le fichier n'est pas dans la corbeille");
        }
        this.deletedAt = null;
        this.deletedBy = null;
    }

    private void requireStatus(FileStatus expected) {
        if (status != expected) {
            throw new IllegalStateException("Transition impossible depuis l'etat " + status);
        }
    }

    public boolean isDeleted() {
        return deletedAt != null;
    }

    public UUID getFolderId() {
        return folderId;
    }

    public String getName() {
        return name;
    }

    public String getContentType() {
        return contentType;
    }

    public long getSize() {
        return size;
    }

    /** SHA-256 du contenu en clair, en hexadecimal ; {@code null} tant que l'envoi n'est pas termine. */
    public String getSha256() {
        return sha256;
    }

    public String getStorageKey() {
        return storageKey;
    }

    public FileStatus getStatus() {
        return status;
    }

    /** Nom technique de la menace detectee ; {@code null} sauf pour un fichier {@code INFECTED}. */
    public String getScanSignature() {
        return scanSignature;
    }

    public Instant getScannedAt() {
        return scannedAt;
    }

    public boolean isSensitive() {
        return sensitive;
    }

    public Instant getDeletedAt() {
        return deletedAt;
    }

    public UUID getDeletedBy() {
        return deletedBy;
    }
}
