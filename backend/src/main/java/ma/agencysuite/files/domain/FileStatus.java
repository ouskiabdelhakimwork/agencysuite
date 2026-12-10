package ma.agencysuite.files.domain;

/**
 * Etat d'un fichier : envoi, analyse antivirus, verdict. Seul {@link #CLEAN} est telechargeable : tout autre etat est
 * une quarantaine (ADR-12).
 */
public enum FileStatus {

    /** Envoi en cours : la fiche et la reservation d'espace existent, le contenu n'est pas (encore) stocke. */
    UPLOADING,
    /** Contenu stocke, analyse antivirus en attente (ou en cours de reprise). Quarantaine. */
    PENDING,
    /** Analyse terminee, aucun virus : telechargeable. */
    CLEAN,
    /** Virus detecte : contenu efface du stockage, la fiche reste visible avec le motif (signature). */
    INFECTED,
    /** L'analyse n'a jamais abouti (antivirus indisponible apres toutes les reprises) : quarantaine, relancable. */
    SCAN_FAILED;

    public boolean isDownloadable() {
        return this == CLEAN;
    }
}
