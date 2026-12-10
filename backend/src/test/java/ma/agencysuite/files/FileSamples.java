package ma.agencysuite.files;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import ma.agencysuite.files.infrastructure.OoxmlClassifier;

/**
 * Contenus de test <b>construits en memoire</b> (jamais ecrits sur disque, jamais versionnes comme fichiers) : debuts
 * valides des types acceptes et refuses, et remplissage deterministe pour les gros fichiers. Aucun contenu reel,
 * aucune donnee personnelle. Ces contenus minimaux ne sont pas produits par Word ou Excel : voir le compte rendu.
 */
public final class FileSamples {

    private FileSamples() {
    }

    // ---- types acceptes

    public static byte[] pdf() {
        return concat(ascii("%PDF-1.4\n%"), bytes(0xE2, 0xE3, 0xCF, 0xD3),
                ascii("\n1 0 obj<</Type/Catalog>>endobj\ntrailer<</Root 1 0 R>>\n%%EOF\n"));
    }

    public static byte[] jpeg() {
        return concat(bytes(0xFF, 0xD8, 0xFF, 0xE0, 0, 0x10), ascii("JFIF"), bytes(0, 1, 1, 0, 0, 1, 0, 1, 0, 0, 0xFF,
                0xD9));
    }

    public static byte[] png() {
        return concat(bytes(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 13), ascii("IHDR"),
                bytes(0, 0, 0, 1, 0, 0, 0, 1, 8, 2, 0, 0, 0, 0x90, 0x77, 0x53, 0xDE));
    }

    public static byte[] heic() {
        return isoBaseMedia("heic", "mif1heic");
    }

    public static byte[] heif() {
        return isoBaseMedia("mif1", "heic");
    }

    public static byte[] csv() {
        return ascii("nom,ville\nAmina Test,Rabat\nYoussef Test,Fes\n");
    }

    public static byte[] text() {
        return ascii("Note de test, sans donnee personnelle.\n");
    }

    public static byte[] docx() {
        return ooxml("/word/document.xml",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml", 0, false);
    }

    public static byte[] xlsx() {
        return ooxml("/xl/workbook.xml",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml", 0, false);
    }

    // ---- types refuses

    /** Document Word avec macros. */
    public static byte[] docm() {
        return ooxml("/word/document.xml", "application/vnd.ms-word.document.macroEnabled.main+xml", 0, false);
    }

    /** Classeur Excel avec macros. */
    public static byte[] xlsm() {
        return ooxml("/xl/workbook.xml", "application/vnd.ms-excel.sheet.macroEnabled.main+xml", 0, false);
    }

    /** Presentation PowerPoint : Office Open XML valide, mais hors liste blanche. */
    public static byte[] pptx() {
        return ooxml("/ppt/presentation.xml",
                "application/vnd.openxmlformats-officedocument.presentationml.presentation.main+xml", 0, false);
    }

    /** Un {@code .docx} qui declare en plus un projet VBA : refuse comme un document a macros. */
    public static byte[] docxDeclaringVba() {
        return ooxml("/word/document.xml",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml", 0, true);
    }

    public static byte[] svg() {
        return ascii("<?xml version=\"1.0\"?><svg xmlns=\"http://www.w3.org/2000/svg\" width=\"1\" height=\"1\">"
                + "<script>void 0</script></svg>");
    }

    public static byte[] html() {
        return ascii("<!DOCTYPE html><html><body><p>test</p></body></html>");
    }

    /** Debut d'un executable Windows (en-tete MZ), sans code. */
    public static byte[] exe() {
        return concat(ascii("MZ"), bytes(0x90, 0, 3, 0, 0, 0, 4, 0, 0, 0, 0xFF, 0xFF), new byte[64]);
    }

    /** Debut d'un executable Linux (en-tete ELF), sans code. */
    public static byte[] elf() {
        return concat(bytes(0x7F, 0x45, 0x4C, 0x46, 2, 1, 1, 0), new byte[64]);
    }

    /** Archive ZIP ordinaire, sans {@code [Content_Types].xml}. */
    public static byte[] plainZip() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            zip.putNextEntry(new ZipEntry("note.txt"));
            zip.write(ascii("contenu neutre"));
            zip.closeEntry();
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
        return out.toByteArray();
    }

    /** Ancien format Office binaire (en-tete OLE), sans contenu. */
    public static byte[] oleDocument() {
        return concat(bytes(0xD0, 0xCF, 0x11, 0xE0, 0xA1, 0xB1, 0x1A, 0xE1), new byte[512]);
    }

    // ---- tailles

    /** Complete {@code head} avec des octets deterministes (sans motif repetitif) jusqu'a exactement {@code size}. */
    public static byte[] padded(byte[] head, int size) {
        if (head.length > size) {
            throw new IllegalArgumentException("Debut plus grand que la taille voulue");
        }
        byte[] out = new byte[size];
        System.arraycopy(head, 0, out, 0, head.length);
        long state = 0x9E3779B97F4A7C15L;
        for (int i = head.length; i < size; i++) {
            state ^= state << 13;
            state ^= state >>> 7;
            state ^= state << 17;
            out[i] = (byte) state;
        }
        return out;
    }

    /** Un PDF de test d'exactement {@code size} octets. */
    public static byte[] pdf(int size) {
        return padded(pdf(), size);
    }

    /** Un {@code .docx} de test d'au moins {@code minSize} octets (entree supplementaire non compressee). */
    public static byte[] docx(int minSize) {
        return ooxml("/word/document.xml",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml", minSize, false);
    }

    /** Un {@code .docx} de test avec une entree supplementaire (nom et contenu donnes), pour les tests d'antivirus. */
    public static byte[] docxWithExtraEntry(String entryName, byte[] entryContent) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            for (var entry : zipEntriesOf(docx()).entrySet()) {
                deflated(zip, entry.getKey(), entry.getValue());
            }
            deflated(zip, entryName, entryContent);
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
        return out.toByteArray();
    }

    private static java.util.Map<String, byte[]> zipEntriesOf(byte[] zipBytes) {
        java.util.LinkedHashMap<String, byte[]> entries = new java.util.LinkedHashMap<>();
        try (java.util.zip.ZipInputStream in = new java.util.zip.ZipInputStream(
                new java.io.ByteArrayInputStream(zipBytes))) {
            for (ZipEntry entry = in.getNextEntry(); entry != null; entry = in.getNextEntry()) {
                entries.put(entry.getName(), in.readAllBytes());
            }
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
        return entries;
    }

    // ---- construction

    /**
     * Document Office Open XML minimal : {@code [Content_Types].xml} en PREMIERE entree (comme Word et Excel), puis
     * les relations et la partie principale. {@code minSize} > 0 ajoute une entree stockee (non compressee) pour
     * atteindre au moins cette taille.
     */
    static byte[] ooxml(String mainPart, String mainContentType, int minSize, boolean declareVba) {
        String contentTypes = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
                + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                + (declareVba ? "<Default Extension=\"bin\" ContentType=\"" + OoxmlClassifier.VBA_PROJECT + "\"/>" : "")
                + "<Override PartName=\"" + mainPart + "\" ContentType=\"" + mainContentType + "\"/></Types>";
        String rels = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/"
                + "relationships/officeDocument\" Target=\"" + mainPart.substring(1) + "\"/></Relationships>";
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            deflated(zip, "[Content_Types].xml", ascii(contentTypes));
            deflated(zip, "_rels/.rels", ascii(rels));
            deflated(zip, mainPart.substring(1), ascii("<document/>"));
            if (minSize > 0) {
                stored(zip, "word/media/blob.bin", padded(new byte[0], Math.max(minSize, 1024)));
            }
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
        return out.toByteArray();
    }

    private static void deflated(ZipOutputStream zip, String name, byte[] content) throws java.io.IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(content);
        zip.closeEntry();
    }

    private static void stored(ZipOutputStream zip, String name, byte[] content) throws java.io.IOException {
        ZipEntry entry = new ZipEntry(name);
        entry.setMethod(ZipEntry.STORED);
        entry.setSize(content.length);
        entry.setCompressedSize(content.length);
        CRC32 crc = new CRC32();
        crc.update(content);
        entry.setCrc(crc.getValue());
        zip.putNextEntry(entry);
        zip.write(content);
        zip.closeEntry();
    }

    private static byte[] isoBaseMedia(String majorBrand, String compatibleBrands) {
        byte[] body = concat(ascii("ftyp"), ascii(majorBrand), bytes(0, 0, 0, 0), ascii(compatibleBrands));
        int size = body.length + 4;
        return concat(bytes(0, 0, (size >> 8) & 0xFF, size & 0xFF), body, new byte[64]);
    }

    public static byte[] ascii(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    public static byte[] bytes(int... values) {
        byte[] out = new byte[values.length];
        for (int i = 0; i < values.length; i++) {
            out[i] = (byte) values[i];
        }
        return out;
    }

    public static byte[] concat(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] part : parts) {
            out.writeBytes(part);
        }
        return out.toByteArray();
    }
}
