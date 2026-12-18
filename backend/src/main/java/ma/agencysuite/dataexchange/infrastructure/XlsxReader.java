package ma.agencysuite.dataexchange.infrastructure;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import javax.xml.parsers.ParserConfigurationException;
import ma.agencysuite.dataexchange.domain.RejectionReason;
import org.apache.poi.openxml4j.exceptions.InvalidFormatException;
import org.apache.poi.openxml4j.exceptions.OpenXML4JException;
import org.apache.poi.openxml4j.opc.OPCPackage;
import org.apache.poi.openxml4j.opc.PackagePart;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.util.XMLHelper;
import org.apache.poi.xssf.eventusermodel.ReadOnlySharedStringsTable;
import org.apache.poi.xssf.eventusermodel.XSSFReader;
import org.apache.poi.xssf.model.StylesTable;
import org.apache.poi.xssf.usermodel.XSSFCellStyle;
import org.apache.poi.xssf.usermodel.XSSFRelation;
import org.springframework.stereotype.Component;
import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.XMLReader;
import org.xml.sax.helpers.DefaultHandler;

/**
 * Lecture en flux de la <b>premiere feuille</b> d'un classeur deja controle ({@link ArchiveInspector}). La feuille est
 * analysee par ce lecteur SAX plutot que par {@code XSSFSheetXMLHandler}, qui applique le format d'affichage d'Excel
 * aux nombres : un ICE de 15 chiffres ou un telephone arriveraient deformes. Ici un nombre est rendu en ecriture
 * decimale simple. Les formules ne sont jamais calculees : seule la valeur en cache est lue.
 */
@Component
public class XlsxReader {

    public static final int MAX_STYLES_BYTES = 10 * 1024 * 1024;
    public static final int MAX_THEME_BYTES = 10 * 1024 * 1024;

    private static final int MAX_NUMBER_LENGTH = 64;
    /** Les nombres d'Excel vont jusqu'a environ 1E308 et descendent jusqu'a 1E-307. */
    private static final int MAX_NUMBER_SCALE = 400;

    public void read(byte[] workbook, SheetConsumer consumer) {
        try (InputStream in = new ByteArrayInputStream(workbook)) {
            OPCPackage pkg = OPCPackage.open(in);
            try {
                readFirstSheet(pkg, new RowCollector(consumer));
            } finally {
                // Lecture seule : rien n'est jamais reecrit
                pkg.revert();
            }
        } catch (RejectedContentException e) {
            throw e;
        } catch (IOException | OpenXML4JException | SAXException | ParserConfigurationException
                | RuntimeException e) {
            // Le message de l'exception peut citer une valeur du fichier : il n'est jamais repris
            throw new RejectedContentException(RejectionReason.FILE_UNREADABLE);
        }
    }

    private void readFirstSheet(OPCPackage pkg, RowCollector rows)
            throws IOException, OpenXML4JException, SAXException, ParserConfigurationException {
        requireSmallStyles(pkg);
        XSSFReader reader = new XSSFReader(pkg);
        ReadOnlySharedStringsTable strings = new ReadOnlySharedStringsTable(pkg, false);
        Iterator<InputStream> sheets = reader.getSheetsData();
        if (!sheets.hasNext()) {
            throw new RejectedContentException(RejectionReason.NO_DATA_ROWS);
        }
        DateCells dates = new DateCells(reader.getStylesTable(), uses1904(reader));
        try (InputStream sheet = sheets.next()) {
            parse(sheet, new SheetHandler(strings, dates, rows));
        }
        rows.finish();
    }

    /**
     * POI charge la feuille de styles et le theme en entier, en arbres d'objets bien plus gros que le XML : les deux
     * sont bornes avant. Les parties sont cherchees par type de contenu, comme {@code XSSFReader.getStylesTable} et
     * {@code getThemesTable}, quel que soit leur nom.
     */
    private static void requireSmallStyles(OPCPackage pkg) throws IOException, InvalidFormatException {
        requireSmall(pkg, XSSFRelation.STYLES.getContentType(), MAX_STYLES_BYTES);
        requireSmall(pkg, XSSFRelation.THEME.getContentType(), MAX_THEME_BYTES);
    }

    private static void requireSmall(OPCPackage pkg, String contentType, int maxBytes)
            throws IOException, InvalidFormatException {
        for (PackagePart part : pkg.getPartsByContentType(contentType)) {
            try (InputStream in = part.getInputStream()) {
                if (in.readNBytes(maxBytes + 1).length > maxBytes) {
                    throw new RejectedContentException(RejectionReason.ARCHIVE_REFUSED);
                }
            }
        }
    }

    private static void parse(InputStream xml, DefaultHandler handler)
            throws IOException, SAXException, ParserConfigurationException {
        XMLReader parser = XMLHelper.newXMLReader();
        parser.setContentHandler(handler);
        parser.parse(new InputSource(xml));
    }

    /** Indicateur {@code date1904} de {@code <workbookPr>}, lu comme {@code XSSFWorkbook.isDate1904}. */
    private static boolean uses1904(XSSFReader reader)
            throws IOException, OpenXML4JException, SAXException, ParserConfigurationException {
        boolean[] date1904 = {false};
        try (InputStream workbook = reader.getWorkbookData()) {
            parse(workbook, new DefaultHandler() {
                @Override
                public void startElement(String uri, String localName, String qName, Attributes attributes) {
                    if ("workbookPr".equals(localName)) {
                        String value = attributes.getValue("date1904");
                        date1904[0] = "1".equals(value) || "true".equals(value);
                    }
                }
            });
        }
        return date1904[0];
    }

    /** Dates des cellules dont le <b>format</b> est une date : un nombre simple n'est jamais pris pour une date. */
    private static final class DateCells {

        private final StylesTable styles;
        private final boolean date1904;
        private final Map<String, Boolean> dateStyles = new HashMap<>();

        DateCells(StylesTable styles, boolean date1904) {
            this.styles = styles;
            this.date1904 = date1904;
        }

        /**
         * @param style attribut {@code s} de la cellule, ou {@code null}
         * @param number valeur numerique, deja bornee
         * @return la date, ou {@code null} si le format n'est pas une date ou si le nombre n'en est pas une
         */
        LocalDate of(String style, String number) {
            if (styles == null || !dateStyles.computeIfAbsent(style == null ? "0" : style, this::isDate)) {
                return null;
            }
            LocalDateTime date = DateUtil.getLocalDateTime(Double.parseDouble(number), date1904);
            return date == null ? null : date.toLocalDate();
        }

        private boolean isDate(String style) {
            XSSFCellStyle found = styles.getStyleAt(Integer.parseInt(style));
            return found != null && DateUtil.isADateFormat(found.getDataFormat(), found.getDataFormatString());
        }
    }

    private static final class SheetHandler extends DefaultHandler {

        private final ReadOnlySharedStringsTable strings;
        private final RowCollector rows;
        private final DateCells dateCells;
        private final List<String> cells = new ArrayList<>();
        private final Map<Integer, LocalDate> dates = new HashMap<>();
        private final StringBuilder text = new StringBuilder();
        private int rowNumber;
        private int column;
        private String type;
        private String style;
        private boolean readingText;
        private boolean phonetic;

        SheetHandler(ReadOnlySharedStringsTable strings, DateCells dateCells, RowCollector rows) {
            this.strings = strings;
            this.dateCells = dateCells;
            this.rows = rows;
        }

        @Override
        public void startElement(String uri, String localName, String qName, Attributes attributes) {
            switch (localName) {
                case "row" -> {
                    String number = attributes.getValue("r");
                    rowNumber = number == null ? rowNumber + 1 : Integer.parseInt(number);
                    cells.clear();
                    dates.clear();
                    column = 0;
                }
                case "c" -> {
                    String reference = attributes.getValue("r");
                    if (reference != null) {
                        column = columnOf(reference);
                    }
                    type = attributes.getValue("t");
                    style = attributes.getValue("s");
                    text.setLength(0);
                }
                // v : valeur (ou valeur en cache d'une formule) ; t : texte en ligne
                case "v", "t" -> readingText = !phonetic;
                case "rPh" -> phonetic = true;
                default -> {
                }
            }
        }

        @Override
        public void characters(char[] chars, int start, int length) {
            if (readingText) {
                text.append(chars, start, length);
            }
        }

        @Override
        public void endElement(String uri, String localName, String qName) {
            switch (localName) {
                case "v", "t" -> readingText = false;
                case "rPh" -> phonetic = false;
                case "c" -> {
                    String value = value();
                    if (!value.isEmpty()) {
                        // Au-dela de la limite, une seule colonne de plus suffit a faire refuser le fichier
                        int target = Math.min(column, SheetConsumer.MAX_COLUMNS);
                        while (cells.size() <= target) {
                            cells.add("");
                        }
                        cells.set(target, value);
                        LocalDate date = date(value);
                        if (date != null) {
                            dates.put(target, date);
                        }
                    }
                    column++;
                }
                case "row" -> rows.row(rowNumber, cells, dates);
                default -> {
                }
            }
        }

        /** Cellule numerique au format date, ou cellule de type date ({@code t="d"}, texte ISO 8601). */
        private LocalDate date(String value) {
            if (type == null || "n".equals(type)) {
                return dateCells.of(style, value);
            }
            if ("d".equals(type) && value.length() >= 10) {
                try {
                    return LocalDate.parse(value.substring(0, 10));
                } catch (DateTimeParseException e) {
                    return null;
                }
            }
            return null;
        }

        private String value() {
            String raw = text.toString();
            if (raw.isEmpty()) {
                return "";
            }
            if (type == null || "n".equals(type)) {
                return plainNumber(raw.strip());
            }
            return switch (type) {
                case "s" -> strings.getItemAt(Integer.parseInt(raw.strip())).getString();
                case "b" -> "0".equals(raw.strip()) ? "FALSE" : "TRUE";
                // "str" (resultat texte d'une formule), "inlineStr", "d", "e"
                default -> raw;
            };
        }

        /**
         * Ecriture decimale simple d'un nombre. Longueur et exposant sont bornes avant tout calcul : {@code 1E999999999}
         * donnerait une chaine d'un milliard de caracteres. Un nombre d'Excel reste bien en deca.
         */
        private static String plainNumber(String raw) {
            if (raw.length() > MAX_NUMBER_LENGTH) {
                throw new RejectedContentException(RejectionReason.FILE_UNREADABLE);
            }
            BigDecimal number = new BigDecimal(raw);
            if (Math.abs((long) number.scale()) > MAX_NUMBER_SCALE) {
                throw new RejectedContentException(RejectionReason.FILE_UNREADABLE);
            }
            return number.stripTrailingZeros().toPlainString();
        }

        /** Index de colonne (a partir de 0) d'une reference comme {@code AB12}. */
        private static int columnOf(String reference) {
            int index = 0;
            for (int i = 0; i < reference.length() && index <= SheetConsumer.MAX_COLUMNS; i++) {
                char c = reference.charAt(i);
                if (c < 'A' || c > 'Z') {
                    break;
                }
                index = index * 26 + (c - 'A' + 1);
            }
            return Math.max(index - 1, 0);
        }
    }
}
