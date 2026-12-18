package ma.agencysuite.dataexchange.infrastructure;

import java.io.BufferedWriter;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.math.BigDecimal;
import java.math.MathContext;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.springframework.stereotype.Component;

/**
 * Classeur {@code .xlsx} d'une liste exportee (US-305) : une feuille, ligne de titres en gras et figee. Le fichier est
 * ecrit a la main, partie par partie, dans une archive zip <b>en memoire</b>.
 *
 * <p><b>Pourquoi pas POI.</b> {@code SXSSFWorkbook} ecrit ses feuilles dans des fichiers temporaires en clair (sa
 * variante chiffree en laisse aussi sur le disque), et {@code XSSFWorkbook} garde un objet par cellule : plus de 192 Mio
 * de tas pour 10 000 voyageurs de 15 colonnes. Ici les lignes sont ecrites en XML au fil de l'eau dans l'archive
 * comprimee : la memoire est de l'ordre de la taille du fichier (quelques Mio), sans aucun fichier sur le disque. POI ne
 * sert qu'a relire le resultat, dans les tests et a l'import.
 *
 * <p><b>Cellules.</b> Un texte est toujours une chaine en ligne ({@code t="inlineStr"}), jamais une formule ; un texte qui
 * commence par {@code =}, {@code +}, {@code -}, {@code @}, une tabulation ou un retour chariot porte en plus le prefixe
 * d'apostrophe d'Excel ({@code quotePrefix}). Une date est un nombre de jours au format {@code jj/mm/aaaa}. Un montant
 * est un nombre seulement s'il tient exactement (au plus 15 chiffres significatifs, sans arrondi), sinon un texte.
 *
 * <p><b>XML.</b> Tout texte est echappe ({@code & < > " '}). Les caracteres que XML 1.0 interdit (controles hors
 * tabulation, saut de ligne et retour chariot, demi-paires de substitution, U+FFFE et U+FFFF) sont retires, ainsi que
 * les controles C1 ; jamais recopies.
 */
@Component
public class ListWorkbookWriter {

    /** Limite d'Excel pour une cellule de texte. */
    static final int MAX_TEXT = 32_767;
    static final int MAX_EXACT_DIGITS = 15;
    static final int MAX_SHEET_NAME = 31;

    private static final int STYLE_DEFAULT = 0;
    private static final int STYLE_TITLE = 1;
    private static final int STYLE_DATE = 2;
    private static final int STYLE_TEXT_PREFIXED = 3;
    private static final int STYLE_TEXT = 4;

    private static final LocalDate EXCEL_EPOCH = LocalDate.of(1899, 12, 30);
    /** Avant le 1er mars 1900, Excel compte un 29 fevrier 1900 qui n'a pas existe : numerotation decalee d'un jour. */
    private static final LocalDate EXCEL_LEAP_BUG = LocalDate.of(1900, 3, 1);
    private static final LocalDate EXCEL_FIRST_DAY = LocalDate.of(1900, 1, 1);
    private static final double COLUMN_WIDTH = 24;

    private static final String MAIN_NS = "http://schemas.openxmlformats.org/spreadsheetml/2006/main";
    private static final String REL_NS = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";
    private static final String PACKAGE_REL_NS = "http://schemas.openxmlformats.org/package/2006/relationships";
    private static final String XML_HEADER = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n";

    /**
     * @param rows une ligne par tableau, une valeur par colonne : {@code String}, {@code LocalDate},
     *        {@code BigDecimal}, {@code Integer} ou {@code null} (cellule vide)
     */
    public byte[] write(String sheetName, boolean rightToLeft, List<String> titles, List<Object[]> rows) {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream(); ZipOutputStream zip = new ZipOutputStream(out)) {
            zip.setLevel(java.util.zip.Deflater.DEFAULT_COMPRESSION);
            part(zip, "[Content_Types].xml", contentTypes());
            part(zip, "_rels/.rels", rootRelationships());
            part(zip, "xl/workbook.xml", workbook(sheetName));
            part(zip, "xl/_rels/workbook.xml.rels", workbookRelationships());
            part(zip, "xl/styles.xml", styles());
            zip.putNextEntry(new ZipEntry("xl/worksheets/sheet1.xml"));
            Writer writer = new BufferedWriter(new OutputStreamWriter(zip, StandardCharsets.UTF_8), 1 << 16);
            sheet(writer, rightToLeft, titles, rows);
            writer.flush();
            zip.closeEntry();
            zip.finish();
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException("Ecriture du classeur impossible", e);
        }
    }

    // ---- parties fixes

    private static void part(ZipOutputStream zip, String name, String content) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(content.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    private static String contentTypes() {
        return XML_HEADER
                + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
                + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                + "<Override PartName=\"/xl/workbook.xml\" ContentType=\""
                + "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>"
                + "<Override PartName=\"/xl/worksheets/sheet1.xml\" ContentType=\""
                + "application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>"
                + "<Override PartName=\"/xl/styles.xml\" ContentType=\""
                + "application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml\"/>"
                + "</Types>";
    }

    private static String rootRelationships() {
        return XML_HEADER + "<Relationships xmlns=\"" + PACKAGE_REL_NS + "\">"
                + "<Relationship Id=\"rId1\" Type=\"" + REL_NS + "/officeDocument\" Target=\"xl/workbook.xml\"/>"
                + "</Relationships>";
    }

    private static String workbook(String sheetName) {
        return XML_HEADER + "<workbook xmlns=\"" + MAIN_NS + "\" xmlns:r=\"" + REL_NS + "\">"
                + "<bookViews><workbookView/></bookViews>"
                + "<sheets><sheet name=\"" + escape(sheetNameOf(sheetName)) + "\" sheetId=\"1\" r:id=\"rId1\"/></sheets>"
                + "</workbook>";
    }

    private static String workbookRelationships() {
        return XML_HEADER + "<Relationships xmlns=\"" + PACKAGE_REL_NS + "\">"
                + "<Relationship Id=\"rId1\" Type=\"" + REL_NS + "/worksheet\" Target=\"worksheets/sheet1.xml\"/>"
                + "<Relationship Id=\"rId2\" Type=\"" + REL_NS + "/styles\" Target=\"styles.xml\"/>"
                + "</Relationships>";
    }

    /**
     * Feuille de styles minimale : 0 normal, 1 titre en gras, 2 date {@code jj/mm/aaaa}, 3 texte avec prefixe
     * d'apostrophe, 4 texte (format {@code @}).
     */
    private static String styles() {
        return XML_HEADER + "<styleSheet xmlns=\"" + MAIN_NS + "\">"
                + "<numFmts count=\"1\"><numFmt numFmtId=\"164\" formatCode=\"dd/mm/yyyy\"/></numFmts>"
                + "<fonts count=\"2\"><font><sz val=\"11\"/><name val=\"Calibri\"/></font>"
                + "<font><b/><sz val=\"11\"/><name val=\"Calibri\"/></font></fonts>"
                + "<fills count=\"2\"><fill><patternFill patternType=\"none\"/></fill>"
                + "<fill><patternFill patternType=\"gray125\"/></fill></fills>"
                + "<borders count=\"1\"><border><left/><right/><top/><bottom/><diagonal/></border></borders>"
                + "<cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs>"
                + "<cellXfs count=\"5\">"
                + "<xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\"/>"
                + "<xf numFmtId=\"0\" fontId=\"1\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyFont=\"1\"/>"
                + "<xf numFmtId=\"164\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyNumberFormat=\"1\"/>"
                + "<xf numFmtId=\"49\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyNumberFormat=\"1\" "
                + "quotePrefix=\"1\"/>"
                + "<xf numFmtId=\"49\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyNumberFormat=\"1\"/>"
                + "</cellXfs>"
                + "<cellStyles count=\"1\"><cellStyle name=\"Normal\" xfId=\"0\" builtinId=\"0\"/></cellStyles>"
                + "</styleSheet>";
    }

    // ---- feuille

    private static void sheet(Writer w, boolean rightToLeft, List<String> titles, List<Object[]> rows)
            throws IOException {
        w.write(XML_HEADER);
        w.write("<worksheet xmlns=\"" + MAIN_NS + "\">");
        w.write("<sheetViews><sheetView workbookViewId=\"0\"" + (rightToLeft ? " rightToLeft=\"1\"" : "") + ">"
                + "<pane ySplit=\"1\" topLeftCell=\"A2\" activePane=\"bottomLeft\" state=\"frozen\"/>"
                + "<selection pane=\"bottomLeft\"/></sheetView></sheetViews>");
        w.write("<sheetFormatPr defaultRowHeight=\"15\"/>");
        if (!titles.isEmpty()) {
            w.write("<cols><col min=\"1\" max=\"" + titles.size() + "\" width=\"" + COLUMN_WIDTH
                    + "\" customWidth=\"1\"/></cols>");
        }
        w.write("<sheetData>");
        w.write("<row r=\"1\">");
        for (int column = 0; column < titles.size(); column++) {
            text(w, 1, column, clean(titles.get(column)), STYLE_TITLE);
        }
        w.write("</row>\n");
        int number = 2;
        for (Object[] values : rows) {
            w.write("<row r=\"" + number + "\">");
            for (int column = 0; column < values.length; column++) {
                cell(w, number, column, values[column]);
            }
            w.write("</row>\n");
            number++;
        }
        w.write("</sheetData></worksheet>");
    }

    private static void cell(Writer w, int row, int column, Object value) throws IOException {
        switch (value) {
            case null -> {
            }
            case String string -> {
                String clean = clean(string);
                if (!clean.isEmpty()) {
                    text(w, row, column, clean, startsLikeFormula(clean) ? STYLE_TEXT_PREFIXED : STYLE_TEXT);
                }
            }
            case LocalDate day -> date(w, row, column, day);
            case BigDecimal amount -> {
                if (fitsExactly(amount)) {
                    number(w, row, column, amount.stripTrailingZeros().toPlainString());
                } else {
                    String plain = amount.stripTrailingZeros().toPlainString();
                    text(w, row, column, plain, startsLikeFormula(plain) ? STYLE_TEXT_PREFIXED : STYLE_TEXT);
                }
            }
            case Integer integer -> number(w, row, column, Integer.toString(integer));
            default -> throw new IllegalArgumentException("Type de cellule non pris en charge");
        }
    }

    /** Texte deja nettoye (ou titre) : chaine en ligne, jamais une formule. */
    private static void text(Writer w, int row, int column, String value, int style) throws IOException {
        w.write("<c r=\"" + reference(row, column) + "\" s=\"" + style + "\" t=\"inlineStr\"><is>"
                + "<t xml:space=\"preserve\">");
        w.write(escape(value));
        w.write("</t></is></c>");
    }

    private static void number(Writer w, int row, int column, String plain) throws IOException {
        w.write("<c r=\"" + reference(row, column) + "\" s=\"" + STYLE_DEFAULT + "\"><v>" + plain + "</v></c>");
    }

    private static void date(Writer w, int row, int column, LocalDate day) throws IOException {
        if (day.isBefore(EXCEL_FIRST_DAY)) {
            // Excel ne sait pas numeroter ces jours : le texte jj/mm/aaaa, que l'import relit aussi
            String shown = String.format("%02d/%02d/%04d", day.getDayOfMonth(), day.getMonthValue(), day.getYear());
            text(w, row, column, shown, STYLE_TEXT);
            return;
        }
        long serial = day.isBefore(EXCEL_LEAP_BUG) ? ChronoUnit.DAYS.between(EXCEL_EPOCH, day) - 1
                : ChronoUnit.DAYS.between(EXCEL_EPOCH, day);
        w.write("<c r=\"" + reference(row, column) + "\" s=\"" + STYLE_DATE + "\"><v>" + serial + "</v></c>");
    }

    // ---- aides

    /** Reference de cellule : lettres de colonne (A, B... Z, AA...) puis numero de ligne. */
    static String reference(int row, int column) {
        StringBuilder letters = new StringBuilder();
        int index = column;
        do {
            letters.insert(0, (char) ('A' + index % 26));
            index = index / 26 - 1;
        } while (index >= 0);
        return letters.append(row).toString();
    }

    /** Nom de feuille accepte par Excel : 31 caracteres au plus, sans {@code [ ] : * ? / \}. */
    static String sheetNameOf(String name) {
        String cleaned = clean(name).replaceAll("[\\[\\]:*?/\\\\]", " ").strip();
        if (cleaned.isEmpty()) {
            cleaned = "Export";
        }
        return cleaned.length() > MAX_SHEET_NAME ? cleaned.substring(0, MAX_SHEET_NAME) : cleaned;
    }

    /**
     * Retire ce que XML 1.0 interdit ou deconseille : controles hors tabulation, saut de ligne et retour chariot,
     * controles C1 et DEL, demi-paires de substitution, U+FFFE et U+FFFF ; coupe a la limite d'Excel sans couper une
     * paire de substitution. Rien n'est recopie tel quel.
     */
    static String clean(String value) {
        StringBuilder kept = new StringBuilder(value.length());
        int index = 0;
        while (index < value.length() && kept.length() < MAX_TEXT) {
            int codePoint = value.codePointAt(index);
            index += Character.charCount(codePoint);
            if (allowed(codePoint) && kept.length() + Character.charCount(codePoint) <= MAX_TEXT) {
                kept.appendCodePoint(codePoint);
            }
        }
        return kept.toString();
    }

    private static boolean allowed(int c) {
        if (c == 0x9 || c == 0xA || c == 0xD) {
            return true;
        }
        if (c < 0x20 || (c >= 0x7F && c <= 0x9F)) {
            return false;
        }
        if (c >= 0xD800 && c <= 0xDFFF) {
            // Demi-paire isolee : codePointAt rend alors la moitie seule, dans la plage des substituts
            return false;
        }
        return c != 0xFFFE && c != 0xFFFF && c <= 0x10FFFF;
    }

    /** Echappe le texte d'un element ou d'un attribut ; le retour chariot est ecrit en reference pour rester intact. */
    static String escape(String value) {
        StringBuilder out = new StringBuilder(value.length() + 16);
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '&' -> out.append("&amp;");
                case '<' -> out.append("&lt;");
                case '>' -> out.append("&gt;");
                case '"' -> out.append("&quot;");
                case '\'' -> out.append("&apos;");
                case '\r' -> out.append("&#13;");
                default -> out.append(c);
            }
        }
        return out.toString();
    }

    private static boolean startsLikeFormula(String value) {
        return switch (value.charAt(0)) {
            case '=', '+', '-', '@', '\t', '\r' -> true;
            default -> false;
        };
    }

    /** Vrai si le montant a au plus 15 chiffres significatifs et revient exactement de sa valeur en double. */
    static boolean fitsExactly(BigDecimal amount) {
        BigDecimal plain = amount.stripTrailingZeros();
        return plain.precision() <= MAX_EXACT_DIGITS
                && new BigDecimal(amount.doubleValue()).round(new MathContext(MAX_EXACT_DIGITS))
                        .compareTo(amount) == 0;
    }
}
