package ma.agencysuite.dataexchange.infrastructure;

import static ma.agencysuite.dataexchange.ImportSamples.utf8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.stream.IntStream;
import ma.agencysuite.dataexchange.ImportSamples;
import ma.agencysuite.dataexchange.domain.ImportFormat;
import ma.agencysuite.dataexchange.domain.RejectionReason;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Reconnaissance du format, limites de l'archive et lecture des classeurs et des CSV, sans Spring. */
class ImportReadersTest {

    private final ArchiveInspector archives = new ArchiveInspector();
    private final FormatDetector detector = new FormatDetector(archives);
    private final XlsxReader xlsx = new XlsxReader();
    private final CsvReader csv = new CsvReader();

    @BeforeAll
    static void applyPoiSettings() {
        new ImportConfiguration();
    }

    private static final class Lines implements SheetConsumer {
        private List<String> titles;
        private final List<List<String>> rows = new ArrayList<>();

        @Override
        public void header(List<String> cells) {
            titles = List.copyOf(cells);
        }

        @Override
        public void row(int rowNumber, List<String> cells) {
            rows.add(List.copyOf(cells));
        }
    }

    private Lines readXlsx(byte[] content) {
        assertThat(detector.detect(content)).isEqualTo(ImportFormat.XLSX);
        Lines lines = new Lines();
        xlsx.read(content, lines);
        return lines;
    }

    private Lines readCsv(byte[] content) {
        assertThat(detector.detect(content)).isEqualTo(ImportFormat.CSV);
        Lines lines = new Lines();
        csv.read(content, lines);
        return lines;
    }

    private static void assertRejected(Runnable action, RejectionReason reason) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(RejectedContentException.class,
                e -> assertThat(e.getReason()).isEqualTo(reason));
    }

    private void assertDetectionRejected(byte[] content, RejectionReason reason) {
        assertRejected(() -> detector.detect(content), reason);
    }

    // ---- format

    @Test
    void refusedFormatsHaveTheirOwnReason() {
        assertDetectionRejected(new byte[0], RejectionReason.FILE_EMPTY);
        assertDetectionRejected(ImportSamples.ole2("Workbook"), RejectionReason.XLS_NOT_SUPPORTED);
        assertDetectionRejected(ImportSamples.ole2("EncryptedPackage"), RejectionReason.WORKBOOK_ENCRYPTED);
        assertDetectionRejected(utf8("%PDF-1.7 fictif"), RejectionReason.FORMAT_NOT_SUPPORTED);
        assertDetectionRejected(ImportSamples.zip(Map.of("a.txt", utf8("a"))), RejectionReason.FORMAT_NOT_SUPPORTED);
        assertDetectionRejected(ImportSamples.zip(ImportSamples.parts(ImportSamples.XLSM_MAIN, "", null)),
                RejectionReason.WORKBOOK_WITH_MACROS);
        Map<String, byte[]> vba = ImportSamples.parts(ImportSamples.XLSX_MAIN, "", null);
        vba.put("xl/vbaProject.bin", new byte[] {1, 2, 3});
        assertDetectionRejected(ImportSamples.zip(vba), RejectionReason.WORKBOOK_WITH_MACROS);
    }

    /** La partie est reconnue a son type de contenu : son nom ne compte pas. */
    @Test
    void aStyleSheetOverTenMebibytesIsRefused() {
        assertThat(readStyled(XlsxReader.MAX_STYLES_BYTES).titles).containsExactly("Nom");
        assertRejected(() -> readStyled(XlsxReader.MAX_STYLES_BYTES + 1), RejectionReason.ARCHIVE_REFUSED);
    }

    /** Meme borne pour le theme du classeur, que POI charge aussi en entier avec les styles. */
    @Test
    void aThemeOverTenMebibytesIsRefused() {
        assertThat(readWithPart(XlsxReader.MAX_THEME_BYTES, "theme", "theme").titles).containsExactly("Nom");
        assertRejected(() -> readWithPart(XlsxReader.MAX_THEME_BYTES + 1, "theme", "theme"),
                RejectionReason.ARCHIVE_REFUSED);
    }

    private Lines readStyled(int size) {
        return readWithPart(size, "styleSheet", "styles");
    }

    /**
     * Classeur dont une partie (feuille de styles ou theme, de racine {@code root}) fait exactement {@code size}
     * octets ; lu sans le controle de l'archive.
     */
    private Lines readWithPart(int size, String root, String kind) {
        Map<String, byte[]> parts = ImportSamples.parts(ImportSamples.XLSX_MAIN,
                "<row r=\"1\"><c r=\"A1\" t=\"inlineStr\"><is><t>Nom</t></is></c></row>"
                        + "<row r=\"2\"><c r=\"A2\" t=\"inlineStr\"><is><t>Fictif</t></is></c></row>", null);
        boolean theme = "theme".equals(kind);
        String start = theme ? "<a:theme xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" name=\"x\">"
                : "<styleSheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">";
        String end = "</" + root.replace("theme", "a:theme") + ">";
        // Commentaire peu compressible : un remplissage repetitif serait refuse comme une « zip bomb »
        StringBuilder filler = new StringBuilder("<!--");
        Random random = new Random(7);
        int length = size - start.length() - end.length() - "-->".length();
        while (filler.length() < length) {
            filler.append(Character.forDigit(random.nextInt(16), 16));
        }
        parts.put("xl/autre.xml", utf8(start + filler + "-->" + end));
        parts.put("[Content_Types].xml", utf8(new String(parts.get("[Content_Types].xml"), StandardCharsets.UTF_8)
                .replace("</Types>", "<Override PartName=\"/xl/autre.xml\" ContentType=\""
                        + (theme ? "application/vnd.openxmlformats-officedocument.theme+xml"
                                : "application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml")
                        + "\"/></Types>")));
        parts.put("xl/_rels/workbook.xml.rels",
                utf8(new String(parts.get("xl/_rels/workbook.xml.rels"), StandardCharsets.UTF_8)
                        .replace("</Relationships>", "<Relationship Id=\"rId9\" Type=\""
                                + "http://schemas.openxmlformats.org/officeDocument/2006/relationships/" + kind + "\" "
                                + "Target=\"autre.xml\"/></Relationships>")));
        Lines lines = new Lines();
        xlsx.read(ImportSamples.zip(parts), lines);
        return lines;
    }

    @Test
    void aZipBombIsRefused() {
        Map<String, byte[]> parts = ImportSamples.parts(ImportSamples.XLSX_MAIN, "", null);
        parts.put("xl/bomb.xml", new byte[20 * 1024 * 1024]);
        assertDetectionRejected(ImportSamples.zip(parts), RejectionReason.ARCHIVE_REFUSED);
    }

    @Test
    void tooManyEntriesAreRefused() {
        Map<String, byte[]> parts = ImportSamples.parts(ImportSamples.XLSX_MAIN, "", null);
        IntStream.range(0, ArchiveInspector.MAX_ENTRIES).forEach(i -> parts.put("x/" + i, new byte[] {1}));
        assertDetectionRejected(ImportSamples.zip(parts), RejectionReason.ARCHIVE_REFUSED);
    }

    // ---- classeur

    @Test
    void numbersStayPlainAndFormulasAreNeverComputed() {
        Lines lines = readXlsx(ImportSamples.workbook("""
                <row r="1"><c r="A1" t="s"><v>0</v></c><c r="B1" t="s"><v>1</v></c><c r="C1" t="inlineStr"><is><t>Total</t></is></c></row>
                <row r="3"><c r="A3"><v>1.23456789012345E14</v></c><c r="B3"><v>612345678</v></c><c r="C3"><f>1+1</f><v>7</v></c></row>
                <row r="4"><c r="B4" t="b"><v>1</v></c></row>
                <row r="5"><c r="A5" t="inlineStr"><is><t></t></is></c></row>
                """, "<si><t>ICE</t></si><si><r><t>Télé</t></r><r><t>phone</t></r></si>"));

        assertThat(lines.titles).containsExactly("ICE", "Téléphone", "Total");
        // 7 est la valeur en cache : la formule 1+1 n'est pas calculee
        assertThat(lines.rows).containsExactly(List.of("123456789012345", "612345678", "7"), List.of("", "TRUE"));
    }

    @Test
    void workbookLimitsAreApplied() {
        List<String> titles = IntStream.range(0, 51).mapToObj(i -> "c" + i).toList();
        assertRejected(() -> readXlsx(ImportSamples.xlsx(List.of(titles, List.of("a")))),
                RejectionReason.TOO_MANY_COLUMNS);
        assertRejected(() -> readXlsx(ImportSamples.xlsx(List.of(List.of("Nom")))), RejectionReason.NO_DATA_ROWS);
        List<List<String>> rows = new ArrayList<>(IntStream.range(0, 10_002).mapToObj(i -> List.of("v" + i)).toList());
        assertRejected(() -> readXlsx(ImportSamples.xlsx(rows)), RejectionReason.TOO_MANY_ROWS);
        assertThat(readXlsx(ImportSamples.xlsx(rows.subList(0, 10_001))).rows).hasSize(10_000);
    }

    /** Un fichier de quelques Ko ne doit ni epuiser la memoire ni monopoliser le processeur. */
    @Test
    void hostileNumbersAndOversizedCellsAreRefused() {
        for (String number : new String[] {"1E999999999", "1E-999999999", "9".repeat(100_000)}) {
            byte[] workbook = ImportSamples.workbook(
                    "<row r=\"1\"><c r=\"A1\"><v>" + number + "</v></c></row>", null);
            assertRejected(() -> xlsx.read(workbook, new Lines()), RejectionReason.FILE_UNREADABLE);
        }
        assertRejected(() -> readXlsx(ImportSamples.xlsx(List.of(List.of("Nom"), List.of(" ".repeat(32_768))))),
                RejectionReason.FILE_UNREADABLE);
        assertRejected(() -> readCsv(utf8("Nom\n" + "x".repeat(32_768) + "\n")), RejectionReason.FILE_UNREADABLE);
    }

    @Test
    void aCsvStartingWithPkIsStillACsv() {
        assertThat(readCsv(utf8("PKG;Nom\n1;Client Fictif\n")).titles).containsExactly("PKG", "Nom");
    }

    @Test
    void aMalformedSheetIsUnreadable() {
        byte[] broken = ImportSamples.workbook("<row r=\"1\"><c", null);
        assertRejected(() -> xlsx.read(broken, new Lines()), RejectionReason.FILE_UNREADABLE);
    }

    /** Le plus grand classeur accepte passe sous toutes les limites : 10 000 lignes de 50 colonnes. */
    @Test
    void aFullSizeWorkbookFitsWithinTheLimits() {
        StringBuilder shared = new StringBuilder();
        StringBuilder sheet = new StringBuilder("<row r=\"1\">");
        for (int c = 0; c < 50; c++) {
            sheet.append("<c r=\"").append(ImportSamples.column(c)).append("1\" t=\"inlineStr\"><is><t>Colonne ")
                    .append(c).append("</t></is></c>");
        }
        sheet.append("</row>");
        int strings = 0;
        for (int r = 2; r <= 10_001; r++) {
            sheet.append("<row r=\"").append(r).append("\">");
            for (int c = 0; c < 50; c++) {
                sheet.append("<c r=\"").append(ImportSamples.column(c)).append(r);
                // Un dixieme de textes tous differents, le reste en nombres comme un export courant
                if (c % 10 == 0) {
                    shared.append("<si><t>Client fictif ").append(r).append('-').append(c)
                            .append(" contact@example.test</t></si>");
                    sheet.append("\" t=\"s\"><v>").append(strings++).append("</v></c>");
                } else {
                    sheet.append("\"><v>").append((r * 31 + c) % 1000).append("</v></c>");
                }
            }
            sheet.append("</row>");
        }
        byte[] content = ImportSamples.workbook(sheet.toString(), shared.toString());

        assertThat(content.length).isLessThanOrEqualTo(5 * 1024 * 1024);
        Lines lines = readXlsx(content);
        assertThat(lines.titles).hasSize(50);
        assertThat(lines.rows).hasSize(10_000).allSatisfy(row -> assertThat(row).hasSize(50));
    }

    // ---- CSV

    @Test
    void csvWithEitherSeparatorBomQuotesAndLineBreaks() {
        Lines semicolon = readCsv(utf8("﻿Nom;Notes\r\n\r\n\"Société fictive\";\"ligne 1\nligne ; 2, \"\"x\"\"\"\r\n;\r\n"));
        assertThat(semicolon.titles).containsExactly("Nom", "Notes");
        assertThat(semicolon.rows).containsExactly(List.of("Société fictive", "ligne 1\nligne ; 2, \"x\""));

        Lines comma = readCsv(utf8("Name,\"City; area\"\nTest,Rabat\n"));
        assertThat(comma.titles).containsExactly("Name", "City; area");
        assertThat(comma.rows).containsExactly(List.of("Test", "Rabat"));
    }

    @Test
    void csvRefusals() {
        String arabic = "Nom;Ville\nعميل;الرباط\n";
        assertDetectionRejected(arabic.getBytes(Charset.forName("windows-1256")),
                RejectionReason.CSV_ENCODING_UNSUPPORTED);
        assertDetectionRejected(arabic.getBytes(StandardCharsets.UTF_16), RejectionReason.CSV_ENCODING_UNSUPPORTED);
        assertDetectionRejected("Nom\nx\n".getBytes(StandardCharsets.UTF_16LE),
                RejectionReason.CSV_ENCODING_UNSUPPORTED);
        assertRejected(() -> readCsv(utf8("Nom;Ville,Pays\na;b\n")), RejectionReason.CSV_SEPARATOR_AMBIGUOUS);
        assertRejected(() -> readCsv(utf8("Nom\n\"non ferme\n")), RejectionReason.FILE_UNREADABLE);
        assertRejected(() -> readCsv(utf8("Nom;Ville\n")), RejectionReason.NO_DATA_ROWS);
        assertRejected(() -> readCsv(utf8("Nom\n" + "x\n".repeat(10_001))), RejectionReason.TOO_MANY_ROWS);
    }
}
