package ma.agencysuite.dataexchange.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.util.DefaultTempFileCreationStrategy;
import org.apache.poi.util.TempFile;
import org.apache.poi.xssf.usermodel.XSSFCellStyle;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

/** Types de cellules du classeur exporte et absence de fichier sur le disque, sans Spring. */
class ListWorkbookWriterTest {

    private final ListWorkbookWriter writer = new ListWorkbookWriter();

    private static Sheet read(byte[] content, XSSFWorkbook[] holder) throws IOException {
        holder[0] = new XSSFWorkbook(new ByteArrayInputStream(content));
        return holder[0].getSheetAt(0);
    }

    @Test
    void aTextIsAlwaysATextCellNeverAFormula() throws IOException {
        List<String> risky = List.of("=1+1", "+212612345678", "-5", "@SUM(A1)", "\t=cmd", "Alami");
        List<Object[]> rows = new ArrayList<>();
        risky.forEach(value -> rows.add(new Object[] {value}));

        XSSFWorkbook[] holder = new XSSFWorkbook[1];
        try {
            Sheet sheet = read(writer.write("Test", false, List.of("Nom"), rows), holder);
            for (int index = 0; index < risky.size(); index++) {
                Cell cell = sheet.getRow(index + 1).getCell(0);
                assertThat(cell.getCellType()).isEqualTo(CellType.STRING);
                assertThat(cell.getStringCellValue()).isEqualTo(risky.get(index));
                boolean prefixed = ((XSSFCellStyle) cell.getCellStyle()).getQuotePrefixed();
                assertThat(prefixed).isEqualTo(!risky.get(index).equals("Alami"));
            }
        } finally {
            holder[0].close();
        }
    }

    @Test
    void titlesAreBoldAndFrozenAndTheSheetFollowsTheDirection() throws IOException {
        XSSFWorkbook[] holder = new XSSFWorkbook[1];
        try {
            Sheet sheet = read(writer.write("Clients", true, List.of("Nom", "Ville"), List.of()), holder);
            assertThat(sheet.getSheetName()).isEqualTo("Clients");
            assertThat(sheet.isRightToLeft()).isTrue();
            assertThat(sheet.getPaneInformation().isFreezePane()).isTrue();
            assertThat((int) sheet.getPaneInformation().getHorizontalSplitTopRow()).isEqualTo(1);
            assertThat(sheet.getRow(0).getCell(1).getStringCellValue()).isEqualTo("Ville");
            assertThat(holder[0].getFontAt(sheet.getRow(0).getCell(0).getCellStyle().getFontIndex()).getBold())
                    .isTrue();
        } finally {
            holder[0].close();
        }
    }

    @Test
    void aDateIsARealDateInDayMonthYearFormat() throws IOException {
        XSSFWorkbook[] holder = new XSSFWorkbook[1];
        try {
            Sheet sheet = read(writer.write("Test", false, List.of("Date"),
                    List.<Object[]>of(new Object[] {LocalDate.of(2001, 3, 4)})), holder);
            Cell cell = sheet.getRow(1).getCell(0);
            assertThat(cell.getCellType()).isEqualTo(CellType.NUMERIC);
            assertThat(DateUtil.isCellDateFormatted(cell)).isTrue();
            assertThat(cell.getLocalDateTimeCellValue().toLocalDate()).isEqualTo(LocalDate.of(2001, 3, 4));
            assertThat(cell.getCellStyle().getDataFormatString()).isEqualTo("dd/mm/yyyy");
        } finally {
            holder[0].close();
        }
    }

    @Test
    void anAmountIsANumberOnlyWhenItFitsExactlyAndIsNeverRounded() throws IOException {
        String fifteenDigits = "12345678901.2345";
        String sixteenDigits = "123456789012.3456";
        String tooPrecise = "1234567890123.45678";
        XSSFWorkbook[] holder = new XSSFWorkbook[1];
        try {
            Sheet sheet = read(writer.write("Test", false, List.of("Montant"), List.of(
                    new Object[] {new BigDecimal("1500.50")}, new Object[] {new BigDecimal(fifteenDigits)},
                    new Object[] {new BigDecimal(sixteenDigits)}, new Object[] {new BigDecimal(tooPrecise)})),
                    holder);
            assertThat(sheet.getRow(1).getCell(0).getCellType()).isEqualTo(CellType.NUMERIC);
            assertThat(sheet.getRow(1).getCell(0).getNumericCellValue()).isEqualTo(1500.5);
            assertThat(sheet.getRow(2).getCell(0).getCellType()).isEqualTo(CellType.NUMERIC);
            assertThat(new BigDecimal(Double.toString(sheet.getRow(2).getCell(0).getNumericCellValue())))
                    .isEqualByComparingTo(fifteenDigits);
            // Au-dela de 15 chiffres significatifs : le texte exact, jamais un nombre arrondi
            assertThat(sheet.getRow(3).getCell(0).getCellType()).isEqualTo(CellType.STRING);
            assertThat(sheet.getRow(3).getCell(0).getStringCellValue()).isEqualTo(sixteenDigits);
            assertThat(sheet.getRow(4).getCell(0).getCellType()).isEqualTo(CellType.STRING);
            assertThat(sheet.getRow(4).getCell(0).getStringCellValue()).isEqualTo(tooPrecise);
        } finally {
            holder[0].close();
        }
    }

    @Test
    void fifteenSignificantDigitsStayANumber() {
        assertThat(ListWorkbookWriter.fitsExactly(new BigDecimal("123456789012.345"))).isTrue();
        assertThat(ListWorkbookWriter.fitsExactly(new BigDecimal("0.1"))).isTrue();
        assertThat(ListWorkbookWriter.fitsExactly(new BigDecimal("1234567890123456"))).isFalse();
        assertThat(ListWorkbookWriter.fitsExactly(new BigDecimal("100000000000000000000"))).isTrue();
    }

    @Test
    void emptyValuesGiveNoCellAndAVeryLongTextIsCutAtTheExcelLimit() throws IOException {
        String longText = "x".repeat(ListWorkbookWriter.MAX_TEXT + 10);
        XSSFWorkbook[] holder = new XSSFWorkbook[1];
        try {
            Sheet sheet = read(writer.write("Test", false, List.of("A", "B", "C"),
                    List.<Object[]>of(new Object[] {null, "", longText})), holder);
            assertThat(sheet.getRow(1).getCell(0)).isNull();
            assertThat(sheet.getRow(1).getCell(1)).isNull();
            assertThat(sheet.getRow(1).getCell(2).getStringCellValue()).hasSize(ListWorkbookWriter.MAX_TEXT);
        } finally {
            holder[0].close();
        }
    }

    @Test
    void markupLookingTextIsEscapedAndComesBackIdentical() throws IOException {
        List<String> texts = List.of("</c><c r=\"Z9\"><v>1</v>", "a]]>b", "<![CDATA[x]]>", "R&D \"q\" 'a' <b>",
                "emoji 😀 fin", "العلمي سارة",
                "=1+1", "+212612345678", "ligne1\nligne2", "tab\there", "a&amp;b", "&#x1;");
        List<Object[]> rows = new ArrayList<>();
        texts.forEach(value -> rows.add(new Object[] {value}));

        XSSFWorkbook[] holder = new XSSFWorkbook[1];
        try {
            Sheet sheet = read(writer.write("Test", false, List.of("A"), rows), holder);
            assertThat(sheet.getLastRowNum()).isEqualTo(texts.size());
            for (int index = 0; index < texts.size(); index++) {
                Cell cell = sheet.getRow(index + 1).getCell(0);
                assertThat(cell.getCellType()).isEqualTo(CellType.STRING);
                assertThat(cell.getStringCellValue()).isEqualTo(texts.get(index));
                assertThat(sheet.getRow(index + 1).getCell(1)).isNull();
            }
        } finally {
            holder[0].close();
        }
    }

    @Test
    void charactersForbiddenInXmlAreDroppedNeverCopied() throws IOException {
        String dirty = "a\u0000b\u0001c\u0008d\u000Be\u000Cf\u001Fg\u007Fh\u0085i￾j￿k\uD800l\uDC00m";
        assertThat(ListWorkbookWriter.clean(dirty)).isEqualTo("abcdefghijklm");
        assertThat(ListWorkbookWriter.clean("tab\t nl\n cr\r")).isEqualTo("tab\t nl\n cr\r");
        assertThat(ListWorkbookWriter.clean("😀")).isEqualTo("😀");

        byte[] content = writer.write("Test", false, List.of("A"), List.<Object[]>of(new Object[] {dirty}));
        XSSFWorkbook[] holder = new XSSFWorkbook[1];
        try {
            Sheet sheet = read(content, holder);
            assertThat(sheet.getRow(1).getCell(0).getStringCellValue()).isEqualTo("abcdefghijklm");
        } finally {
            holder[0].close();
        }
    }

    @Test
    void theSheetXmlHoldsNoRawSpecialCharacterAndNoFormula() throws IOException {
        byte[] content = writer.write("Test", false, List.of("A"),
                List.<Object[]>of(new Object[] {"<x>&\"'\u0001=1+1"}));
        String sheetXml = null;
        try (java.util.zip.ZipInputStream zip = new java.util.zip.ZipInputStream(new ByteArrayInputStream(content))) {
            for (java.util.zip.ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                if (entry.getName().equals("xl/worksheets/sheet1.xml")) {
                    sheetXml = new String(zip.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
                }
            }
        }
        assertThat(sheetXml).contains("&lt;x&gt;&amp;&quot;&apos;=1+1").doesNotContain("<f>").doesNotContain("<f ")
                .doesNotContain("\u0001").doesNotContain("t=\"s\"").doesNotContain("t=\"str\"");
    }

    @Test
    void datesAndColumnReferencesAreExact() throws IOException {
        assertThat(ListWorkbookWriter.reference(1, 0)).isEqualTo("A1");
        assertThat(ListWorkbookWriter.reference(7, 25)).isEqualTo("Z7");
        assertThat(ListWorkbookWriter.reference(7, 26)).isEqualTo("AA7");
        assertThat(ListWorkbookWriter.reference(7, 701)).isEqualTo("ZZ7");
        assertThat(ListWorkbookWriter.reference(7, 702)).isEqualTo("AAA7");
        List<LocalDate> days = List.of(LocalDate.of(1900, 1, 1), LocalDate.of(1900, 2, 28), LocalDate.of(1900, 3, 1),
                LocalDate.of(1999, 12, 31), LocalDate.of(2026, 12, 17), LocalDate.of(2100, 2, 28));
        List<Object[]> rows = new ArrayList<>();
        days.forEach(day -> rows.add(new Object[] {day, Integer.valueOf(7)}));
        XSSFWorkbook[] holder = new XSSFWorkbook[1];
        try {
            Sheet sheet = read(writer.write("Test", false, List.of("D", "N"), rows), holder);
            for (int index = 0; index < days.size(); index++) {
                Cell date = sheet.getRow(index + 1).getCell(0);
                assertThat(date.getLocalDateTimeCellValue().toLocalDate()).isEqualTo(days.get(index));
                assertThat(sheet.getRow(index + 1).getCell(1).getNumericCellValue()).isEqualTo(7.0);
            }
        } finally {
            holder[0].close();
        }
    }

    @Test
    void sheetNamesAreMadeValidForExcel() {
        assertThat(ListWorkbookWriter.sheetNameOf("Clients")).isEqualTo("Clients");
        assertThat(ListWorkbookWriter.sheetNameOf("a/b:c*d?e[f]g\\h")).isEqualTo("a b c d e f g h");
        assertThat(ListWorkbookWriter.sheetNameOf("x".repeat(40))).hasSize(31);
        assertThat(ListWorkbookWriter.sheetNameOf("")).isEqualTo("Export");
    }

    /** Preuve par la conception (zip en memoire, aucun POI) et par le dossier temporaire de la JVM. */
    @Test
    void writingLeavesNothingInTheTemporaryFolder() throws IOException {
        List<Object[]> rows = new ArrayList<>();
        for (int i = 0; i < 2000; i++) {
            rows.add(new Object[] {"Fictif " + i, "ville", LocalDate.of(2001, 1, 1), new BigDecimal("12.5")});
        }
        // Les fichiers temporaires de POI vont dans un dossier dedie au test (strategie du fil courant,
        // restauree a la fin par POI) : il doit rester vide.
        Path dedicated = Files.createTempDirectory("export-test-");
        List<String> before = temporaryFiles();
        try {
            byte[] content = TempFile.withStrategy(new DefaultTempFileCreationStrategy(dedicated.toFile()),
                    () -> writer.write("Test", false, List.of("A", "B", "C", "D"), rows));
            assertThat(content).isNotEmpty();
            try (Stream<Path> files = Files.walk(dedicated)) {
                assertThat(files.filter(Files::isRegularFile).toList()).isEmpty();
            }
            assertThat(temporaryFiles()).isEqualTo(before);
        } finally {
            try (Stream<Path> all = Files.walk(dedicated)) {
                all.sorted(java.util.Comparator.reverseOrder()).forEach(path -> path.toFile().delete());
            }
        }
    }

    /** Premier niveau seulement, entrees « poi* » ; les entrees illisibles sont ignorees, jamais de parcours. */
    private static List<String> temporaryFiles() throws IOException {
        Path tmp = Path.of(System.getProperty("java.io.tmpdir"));
        try (Stream<Path> entries = Files.list(tmp)) {
            return entries.filter(path -> path.getFileName().toString().startsWith("poi"))
                    .filter(Files::isReadable).map(Path::toString).sorted().toList();
        }
    }
}
