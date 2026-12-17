package ma.agencysuite.dataexchange;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Fichiers d'import construits en memoire, jamais ecrits sur disque ; valeurs fictives uniquement. */
public final class ImportSamples {

    public static final String XLSX_MAIN = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml";
    public static final String XLSM_MAIN = "application/vnd.ms-excel.sheet.macroEnabled.main+xml";
    private static final String MAIN_NS = "http://schemas.openxmlformats.org/spreadsheetml/2006/main";
    private static final String REL_NS = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";
    private static final String PACKAGE_REL_NS = "http://schemas.openxmlformats.org/package/2006/relationships";

    private ImportSamples() {
    }

    /** Classeur d'une feuille ; chaque cellule est une chaine en ligne. */
    public static byte[] xlsx(List<List<String>> rows) {
        StringBuilder sheet = new StringBuilder();
        for (int r = 0; r < rows.size(); r++) {
            sheet.append("<row r=\"").append(r + 1).append("\">");
            for (int c = 0; c < rows.get(r).size(); c++) {
                sheet.append("<c r=\"").append(column(c)).append(r + 1).append("\" t=\"inlineStr\"><is><t>")
                        .append(escape(rows.get(r).get(c))).append("</t></is></c>");
            }
            sheet.append("</row>");
        }
        return workbook(sheet.toString(), null);
    }

    /** Classeur dont le contenu de {@code sheetData} est donne tel quel. */
    public static byte[] workbook(String sheetData, String sharedStrings) {
        return zip(parts(XLSX_MAIN, sheetData, sharedStrings));
    }

    /** Parties d'un classeur, modifiables avant {@link #zip}. */
    public static Map<String, byte[]> parts(String mainType, String sheetData, String sharedStrings) {
        Map<String, byte[]> parts = new LinkedHashMap<>();
        String sharedOverride = sharedStrings == null ? "" : "<Override PartName=\"/xl/sharedStrings.xml\" "
                + "ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sharedStrings+xml\"/>";
        parts.put("[Content_Types].xml", utf8("<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
                + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                + "<Override PartName=\"/xl/workbook.xml\" ContentType=\"" + mainType + "\"/>"
                + "<Override PartName=\"/xl/worksheets/sheet1.xml\" "
                + "ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>"
                + sharedOverride + "</Types>"));
        parts.put("_rels/.rels", utf8("<Relationships xmlns=\"" + PACKAGE_REL_NS + "\"><Relationship Id=\"rId1\" "
                + "Type=\"" + REL_NS + "/officeDocument\" Target=\"xl/workbook.xml\"/></Relationships>"));
        parts.put("xl/workbook.xml", utf8("<workbook xmlns=\"" + MAIN_NS + "\" xmlns:r=\"" + REL_NS + "\"><sheets>"
                + "<sheet name=\"Clients\" sheetId=\"1\" r:id=\"rId1\"/></sheets></workbook>"));
        String sharedRel = sharedStrings == null ? "" : "<Relationship Id=\"rId2\" Type=\"" + REL_NS
                + "/sharedStrings\" Target=\"sharedStrings.xml\"/>";
        parts.put("xl/_rels/workbook.xml.rels", utf8("<Relationships xmlns=\"" + PACKAGE_REL_NS + "\">"
                + "<Relationship Id=\"rId1\" Type=\"" + REL_NS + "/worksheet\" Target=\"worksheets/sheet1.xml\"/>"
                + sharedRel + "</Relationships>"));
        parts.put("xl/worksheets/sheet1.xml",
                utf8("<worksheet xmlns=\"" + MAIN_NS + "\"><sheetData>" + sheetData + "</sheetData></worksheet>"));
        if (sharedStrings != null) {
            parts.put("xl/sharedStrings.xml", utf8("<sst xmlns=\"" + MAIN_NS + "\">" + sharedStrings + "</sst>"));
        }
        return parts;
    }

    public static byte[] zip(Map<String, byte[]> parts) {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (ZipOutputStream zip = new ZipOutputStream(out)) {
                for (Map.Entry<String, byte[]> part : parts.entrySet()) {
                    zip.putNextEntry(new ZipEntry(part.getKey()));
                    zip.write(part.getValue());
                    zip.closeEntry();
                }
            }
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** En-tete d'un conteneur OLE2 (ancien .xls, ou classeur chiffre avec {@code EncryptedPackage}). */
    public static byte[] ole2(String entryName) {
        byte[] content = new byte[1024];
        byte[] magic = {(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, (byte) 0xA1, (byte) 0xB1, 0x1A, (byte) 0xE1};
        System.arraycopy(magic, 0, content, 0, magic.length);
        byte[] name = entryName.getBytes(StandardCharsets.UTF_16LE);
        System.arraycopy(name, 0, content, 512, name.length);
        return content;
    }

    public static String column(int index) {
        StringBuilder name = new StringBuilder();
        for (int i = index; i >= 0; i = i / 26 - 1) {
            name.insert(0, (char) ('A' + i % 26));
        }
        return name.toString();
    }

    public static byte[] utf8(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static String escape(String value) {
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
