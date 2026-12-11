package ma.agencysuite.files.infrastructure;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.unit.DataSize;

/**
 * Reglages du module Fichiers (prefixe {@code agencysuite.files}). Aucun secret.
 *
 * @param maxFileSize taille maximale d'un fichier ({@code Content-Length} accepte, et octets lus pendant le depot). Reste
 *        <b>au-dessous</b> de {@code StreamMaxLength} de clamd (50 Mio dans les piles de {@code deploy/}) : un fichier plus
 *        gros que ce que l'antivirus accepte ne pourrait jamais etre analyse. De 1 octet a 50 Mio. 25 Mio par defaut.
 * @param scanMaxAttempts nombre de tentatives de la tache d'analyse avant {@code SCAN_FAILED}. Avec les delais de la file
 *        (10 s, 1 min, 5 min, 30 min, puis 2 h), 10 tentatives couvrent une indisponibilite de l'antivirus d'environ
 *        11 heures. De 1 a 100.
 * @param trashRetention duree de conservation d'un fichier dans la corbeille avant son effacement definitif (objet
 *        efface, fiche supprimee, espace libere). 30 jours par defaut ; de 2 jours a 365 jours (la fonction SQL de
 *        maintenance, V15, refuse un seuil de moins d'un jour ou de plus de 366 jours).
 * @param uploadAbandonedAfter age au-dela duquel une fiche {@code UPLOADING} est un envoi interrompu (instance arretee
 *        en cours d'envoi). Doit largement depasser la duree d'un envoi : 1 heure par defaut ; de 10 minutes a 7 jours
 *        (bornes de V15).
 * @param scanLostMargin marge ajoutee a la duree maximale d'une tache d'analyse (de sa creation a son echec definitif,
 *        calculee d'apres {@code scanMaxAttempts}) pour declarer une analyse perdue. 1 heure par defaut ; de 10 minutes a
 *        7 jours.
 * @param maintenanceEnabled {@code false} coupe la maintenance planifiee (tests, qui la lancent a la main) ; active par
 *        defaut
 * @param maintenanceInterval delai entre deux passages de la maintenance (delai fixe apres la fin du precedent) ; de
 *        1 minute a 24 heures. 15 minutes par defaut.
 * @param maintenanceBatchSize nombre maximal de fichiers traites par travail et par agence a chaque passage (le reste
 *        l'est au passage suivant) ; de 1 a 500. 50 par defaut.
 */
@ConfigurationProperties("agencysuite.files")
public record FilesProperties(
        @DefaultValue("25MB") DataSize maxFileSize,
        @DefaultValue("10") int scanMaxAttempts,
        @DefaultValue("30d") Duration trashRetention,
        @DefaultValue("1h") Duration uploadAbandonedAfter,
        @DefaultValue("1h") Duration scanLostMargin,
        @DefaultValue("true") boolean maintenanceEnabled,
        @DefaultValue("15m") Duration maintenanceInterval,
        @DefaultValue("50") int maintenanceBatchSize) {

    /** Plafond du reglage : {@code StreamMaxLength} de clamd dans les piles de deploy/. */
    static final DataSize CLAMD_STREAM_MAX_LENGTH = DataSize.ofMegabytes(50);

    public FilesProperties {
        if (maxFileSize.toBytes() < 1 || maxFileSize.compareTo(CLAMD_STREAM_MAX_LENGTH) > 0) {
            throw new IllegalArgumentException("agencysuite.files.max-file-size doit etre de 1 octet a 50MB (limite de "
                    + "flux de l'antivirus)");
        }
        if (scanMaxAttempts < 1 || scanMaxAttempts > 100) {
            throw new IllegalArgumentException("agencysuite.files.scan-max-attempts doit etre de 1 a 100");
        }
        requireBetween("trash-retention", trashRetention, Duration.ofDays(2), Duration.ofDays(365));
        requireBetween("upload-abandoned-after", uploadAbandonedAfter, Duration.ofMinutes(10), Duration.ofDays(7));
        requireBetween("scan-lost-margin", scanLostMargin, Duration.ofMinutes(10), Duration.ofDays(7));
        requireBetween("maintenance-interval", maintenanceInterval, Duration.ofMinutes(1), Duration.ofHours(24));
        if (maintenanceBatchSize < 1 || maintenanceBatchSize > 500) {
            throw new IllegalArgumentException("agencysuite.files.maintenance-batch-size doit etre de 1 a 500");
        }
    }

    private static void requireBetween(String name, Duration value, Duration min, Duration max) {
        if (value.compareTo(min) < 0 || value.compareTo(max) > 0) {
            throw new IllegalArgumentException("agencysuite.files." + name + " doit etre de " + min + " a " + max);
        }
    }
}
