package ma.agencysuite.dataexchange.infrastructure;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import ma.agencysuite.dataexchange.domain.ImportFormat;
import ma.agencysuite.dataexchange.domain.RejectionReason;
import org.springframework.stereotype.Component;

/**
 * Format d'un fichier depose, reconnu sur son contenu (jamais sur son nom ni sur le type annonce) : classeur
 * {@code .xlsx} ou texte CSV en UTF-8. Un fichier OLE2 n'est pas analyse : ancien {@code .xls} ou classeur chiffre,
 * distingues par le nom de l'entree {@code EncryptedPackage} de son repertoire (UTF-16LE), tous deux refuses.
 */
@Component
public class FormatDetector {

    private static final byte[] OLE2 = {(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0};
    private static final byte[] ENCRYPTED_PACKAGE = "EncryptedPackage".getBytes(StandardCharsets.UTF_16LE);
    private static final byte[][] KNOWN_BINARIES = {
        {'%', 'P', 'D', 'F'}, {(byte) 0x89, 'P', 'N', 'G'}, {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF}};

    private final ArchiveInspector archives;

    FormatDetector(ArchiveInspector archives) {
        this.archives = archives;
    }

    /** @throws RejectedContentException pour tout ce qui n'est ni un classeur accepte ni un CSV en UTF-8 */
    public ImportFormat detect(byte[] content) {
        if (content.length == 0) {
            throw new RejectedContentException(RejectionReason.FILE_EMPTY);
        }
        // Signature complete d'une entree ZIP : un CSV dont le premier titre commence par « PK » reste un CSV
        if (startsWith(content, new byte[] {'P', 'K', 3, 4})) {
            archives.requireSafeWorkbook(content);
            return ImportFormat.XLSX;
        }
        if (startsWith(content, OLE2)) {
            throw new RejectedContentException(contains(content, ENCRYPTED_PACKAGE)
                    ? RejectionReason.WORKBOOK_ENCRYPTED : RejectionReason.XLS_NOT_SUPPORTED);
        }
        for (byte[] magic : KNOWN_BINARIES) {
            if (startsWith(content, magic)) {
                throw new RejectedContentException(RejectionReason.FORMAT_NOT_SUPPORTED);
            }
        }
        requireUtf8Text(content);
        return ImportFormat.CSV;
    }

    /** Texte du CSV, sans la marque BOM. A appeler apres {@link #detect}. */
    public static String decode(byte[] content) {
        try {
            String text = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(content))
                    .toString();
            // Marque BOM (U+FEFF) eventuelle
            return !text.isEmpty() && text.charAt(0) == 0xFEFF ? text.substring(1) : text;
        } catch (CharacterCodingException e) {
            throw new RejectedContentException(RejectionReason.CSV_ENCODING_UNSUPPORTED);
        }
    }

    private static void requireUtf8Text(byte[] content) {
        String text = decode(content);
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            // Un octet nul trahit de l'UTF-16 sans marque BOM
            if (c == 0) {
                throw new RejectedContentException(RejectionReason.CSV_ENCODING_UNSUPPORTED);
            }
            if (c < 0x20 && c != '\t' && c != '\r' && c != '\n' && c != '\f') {
                throw new RejectedContentException(RejectionReason.FORMAT_NOT_SUPPORTED);
            }
        }
    }

    private static boolean startsWith(byte[] content, byte[] prefix) {
        if (content.length < prefix.length) {
            return false;
        }
        for (int i = 0; i < prefix.length; i++) {
            if (content[i] != prefix[i]) {
                return false;
            }
        }
        return true;
    }

    private static boolean contains(byte[] content, byte[] needle) {
        for (int i = 0; i <= content.length - needle.length; i++) {
            int j = 0;
            while (j < needle.length && content[i + j] == needle[j]) {
                j++;
            }
            if (j == needle.length) {
                return true;
            }
        }
        return false;
    }
}
