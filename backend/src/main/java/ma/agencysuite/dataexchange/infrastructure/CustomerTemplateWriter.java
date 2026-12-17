package ma.agencysuite.dataexchange.infrastructure;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Locale;
import ma.agencysuite.dataexchange.domain.CustomerImportField;
import ma.agencysuite.shared.i18n.SupportedLocale;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.DataValidation;
import org.apache.poi.ss.usermodel.DataValidationHelper;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.util.CellRangeAddressList;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.context.MessageSource;
import org.springframework.stereotype.Component;

/**
 * Modele {@code .xlsx} d'import des clients (US-301), dans la langue de l'utilisateur : une feuille a remplir (titres
 * seuls, listes deroulantes, colonnes au format texte pour garder les zeros de tete) et une feuille d'instructions.
 * Aucune donnee. La feuille a remplir est la premiere : c'est celle qu'on relit.
 */
@Component
public class CustomerTemplateWriter {

    private static final String KEY = "import.customer.";
    private static final int WIDTH = 24 * 256;

    private final MessageSource messages;

    CustomerTemplateWriter(MessageSource messages) {
        this.messages = messages;
    }

    public byte[] write(SupportedLocale language) {
        Locale locale = language.locale();
        boolean rightToLeft = language.direction() == SupportedLocale.TextDirection.RTL;
        try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Font bold = workbook.createFont();
            bold.setBold(true);
            CellStyle title = workbook.createCellStyle();
            title.setFont(bold);
            CellStyle text = workbook.createCellStyle();
            text.setDataFormat(workbook.createDataFormat().getFormat("@"));

            Sheet data = workbook.createSheet(message("sheet.data", locale));
            Sheet help = workbook.createSheet(message("sheet.instructions", locale));
            data.setRightToLeft(rightToLeft);
            help.setRightToLeft(rightToLeft);

            Row header = data.createRow(0);
            Row helpHeader = help.createRow(0);
            cell(helpHeader, 0, message("instructions.column", locale), title);
            cell(helpHeader, 1, message("instructions.required", locale), title);
            cell(helpHeader, 2, message("instructions.format", locale), title);

            for (CustomerImportField field : CustomerImportField.values()) {
                int index = field.ordinal();
                String name = message("column." + field.name(), locale);
                cell(header, index, name, title);
                data.setColumnWidth(index, WIDTH);
                data.setDefaultColumnStyle(index, text);

                Row row = help.createRow(index + 1);
                cell(row, 0, name, null);
                cell(row, 1, message(field.required() ? "instructions.yes" : "instructions.no", locale), null);
                cell(row, 2, message("help." + field.name(), locale), null);
            }
            help.setColumnWidth(0, WIDTH);
            help.setColumnWidth(1, WIDTH / 2);
            help.setColumnWidth(2, 100 * 256);
            data.createFreezePane(0, 1);

            dropDown(data, CustomerImportField.TYPE, labels(locale, "type", "INDIVIDUAL", "COMPANY"));
            dropDown(data, CustomerImportField.SOURCE, labels(locale, "source", "WEBSITE", "WHATSAPP", "PHONE",
                    "EMAIL", "WALK_IN", "REFERRAL", "SOCIAL_MEDIA", "TRADE_SHOW", "OTHER"));

            workbook.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException("Modele d'import impossible a construire", e);
        }
    }

    private List<String> labels(Locale locale, String list, String... codes) {
        return java.util.Arrays.stream(codes).map(code -> message(list + "." + code, locale)).toList();
    }

    private static void dropDown(Sheet sheet, CustomerImportField field, List<String> values) {
        DataValidationHelper helper = sheet.getDataValidationHelper();
        CellRangeAddressList cells = new CellRangeAddressList(1, SheetConsumer.MAX_DATA_ROWS, field.ordinal(),
                field.ordinal());
        DataValidation validation = helper.createValidation(
                helper.createExplicitListConstraint(values.toArray(String[]::new)), cells);
        validation.setShowErrorBox(true);
        sheet.addValidationData(validation);
    }

    private static void cell(Row row, int column, String value, CellStyle style) {
        Cell cell = row.createCell(column);
        cell.setCellValue(value);
        if (style != null) {
            cell.setCellStyle(style);
        }
    }

    private String message(String key, Locale locale) {
        return messages.getMessage(KEY + key, null, locale);
    }
}
