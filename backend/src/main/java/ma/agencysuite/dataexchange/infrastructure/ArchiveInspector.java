package ma.agencysuite.dataexchange.infrastructure;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import ma.agencysuite.dataexchange.domain.RejectionReason;
import ma.agencysuite.shared.document.OoxmlClassifier;
import org.springframework.stereotype.Component;

/**
 * Controle d'un classeur <b>avant</b> Apache POI, qui charge en memoire toutes les entrees decompressees sans plafond
 * sur leur total : l'archive entiere est decompressee ici en flux (sans rien garder, sauf
 * {@code [Content_Types].xml}) et bornee en nombre d'entrees, en taille par entree, en taille totale et en taux de
 * compression. Puis le type declare est verifie : classeur sans macros seulement.
 */
@Component
public class ArchiveInspector {

    public static final long MAX_TOTAL_BYTES = 60L * 1024 * 1024;
    public static final long MAX_ENTRY_BYTES = 50L * 1024 * 1024;
    public static final int MAX_ENTRIES = 100;
    public static final double MIN_INFLATE_RATIO = 0.01d;
    /** En dessous de cette taille decompressee, le taux n'est pas controle (meme seuil que POI). */
    private static final long RATIO_GRACE_BYTES = 100L * 1024;
    private static final int MAX_CONTENT_TYPES_BYTES = OoxmlClassifier.MAX_ENTRY_BYTES;
    private static final String CONTENT_TYPES = "[Content_Types].xml";

    private final OoxmlClassifier classifier = new OoxmlClassifier();

    /** @throws RejectedContentException archive piegee, classeur a macros ou archive qui n'est pas un classeur */
    public void requireSafeWorkbook(byte[] archive) {
        byte[] contentTypes = null;
        boolean macros = false;
        byte[] buffer = new byte[16 * 1024];
        long total = 0;
        int entries = 0;
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(archive))) {
            for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                if (++entries > MAX_ENTRIES) {
                    throw new RejectedContentException(RejectionReason.ARCHIVE_REFUSED);
                }
                if (entry.getName().toLowerCase(Locale.ROOT).endsWith("vbaproject.bin")) {
                    macros = true;
                }
                ByteArrayOutputStream kept = CONTENT_TYPES.equals(entry.getName()) ? new ByteArrayOutputStream()
                        : null;
                long size = 0;
                for (int read = zip.read(buffer); read >= 0; read = zip.read(buffer)) {
                    size += read;
                    total += read;
                    if (size > MAX_ENTRY_BYTES || total > MAX_TOTAL_BYTES
                            || (kept != null && size > MAX_CONTENT_TYPES_BYTES)) {
                        throw new RejectedContentException(RejectionReason.ARCHIVE_REFUSED);
                    }
                    if (kept != null) {
                        kept.write(buffer, 0, read);
                    }
                }
                // La taille compressee n'est connue qu'apres la fermeture (entrees a descripteur de donnees)
                zip.closeEntry();
                long compressed = entry.getCompressedSize();
                if (size > RATIO_GRACE_BYTES && compressed >= 0 && (double) compressed / size < MIN_INFLATE_RATIO) {
                    throw new RejectedContentException(RejectionReason.ARCHIVE_REFUSED);
                }
                if (kept != null) {
                    contentTypes = kept.toByteArray();
                }
            }
        } catch (IOException | IllegalArgumentException e) {
            throw new RejectedContentException(RejectionReason.ARCHIVE_REFUSED);
        }
        if (contentTypes == null) {
            throw new RejectedContentException(RejectionReason.FORMAT_NOT_SUPPORTED);
        }
        String type = classifier.classifyContentTypes(contentTypes);
        if (macros || OoxmlClassifier.XLSM.equals(type) || OoxmlClassifier.VBA_PROJECT.equals(type)) {
            throw new RejectedContentException(RejectionReason.WORKBOOK_WITH_MACROS);
        }
        if (!OoxmlClassifier.XLSX.equals(type)) {
            throw new RejectedContentException(RejectionReason.FORMAT_NOT_SUPPORTED);
        }
    }
}
