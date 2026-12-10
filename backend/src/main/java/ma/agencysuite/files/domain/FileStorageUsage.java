package ma.agencysuite.files.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import ma.agencysuite.shared.persistence.AgencyScopedEntity;

/**
 * Espace de stockage utilise par l'agence courante (une ligne par agence, migration V14) : somme des tailles de tous
 * les fichiers stockes ou en cours d'envoi, corbeille comprise. Toujours lue et modifiee <b>sous verrou de ligne</b>
 * (voir {@code FileStorageUsageRepository#lockForUpdate}) dans la transaction qui ajoute ou retire un fichier : deux
 * depots simultanes ne depassent jamais le quota ensemble.
 */
@Entity
@Table(name = "file_storage_usage")
public class FileStorageUsage extends AgencyScopedEntity {

    @Column(name = "used_bytes", nullable = false)
    private long usedBytes;

    protected FileStorageUsage() {
        // pour JPA
    }

    /** Compteur a zero pour l'agence du perimetre courant (remplie par Hibernate). */
    public static FileStorageUsage empty() {
        return new FileStorageUsage();
    }

    /** Ajoute {@code bytes} a l'espace utilise, si le total reste dans {@code quotaBytes}. */
    public boolean tryReserve(long bytes, long quotaBytes) {
        if (bytes < 0) {
            throw new IllegalArgumentException("Taille negative");
        }
        if (usedBytes > quotaBytes - bytes) {
            return false;
        }
        usedBytes += bytes;
        return true;
    }

    /**
     * Retire {@code bytes} de l'espace utilise. Ne descend jamais sous zero : une liberation en double (reprise apres
     * une panne) ne doit pas bloquer l'agence par une contrainte de base.
     */
    public void release(long bytes) {
        if (bytes < 0) {
            throw new IllegalArgumentException("Taille negative");
        }
        usedBytes = Math.max(0, usedBytes - bytes);
    }

    public long getUsedBytes() {
        return usedBytes;
    }
}
