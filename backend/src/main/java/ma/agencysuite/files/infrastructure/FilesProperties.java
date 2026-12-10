package ma.agencysuite.files.infrastructure;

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
 */
@ConfigurationProperties("agencysuite.files")
public record FilesProperties(
        @DefaultValue("25MB") DataSize maxFileSize,
        @DefaultValue("10") int scanMaxAttempts) {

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
    }
}
