package ma.agencysuite.dataexchange.infrastructure;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import ma.agencysuite.dataexchange.domain.ImportEntityType;
import ma.agencysuite.dataexchange.domain.ImportField;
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
 * Modele {@code .xlsx} d'import (US-301), dans la langue de l'utilisateur : une feuille a remplir (titres seuls, listes
 * deroulantes, colonnes au format texte pour garder les zeros de tete et les dates telles que saisies) et une feuille
 * d'instructions. Aucune donnee. La feuille a remplir est la premiere : c'est celle qu'on relit.
 */
@Component
public class ImportTemplateWriter {

    private static final int WIDTH = 24 * 256;

    private final MessageSource messages;

    ImportTemplateWriter(MessageSource messages) {
        this.messages = messages;
    }

    /** @param dropDowns par champ, les cles de traduction des valeurs proposees */
    public byte[] write(ImportEntityType type, Map<ImportField, List<String>> dropDowns, SupportedLocale language) {
        Locale locale = language.locale();
        String prefix = type.messagePrefix();
        boolean rightToLeft = language.direction() == SupportedLocale.TextDirection.RTL;
        try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Font bold = workbook.createFont();
            bold.setBold(true);
            CellStyle title = workbook.createCellStyle();
            title.setFont(bold);
            CellStyle text = workbook.createCellStyle();
            text.setDataFormat(workbook.createDataFormat().getFormat("@"));

            Sheet data = workbook.createSheet(message(prefix + "sheet.data", locale));
            Sheet help = workbook.createSheet(message(prefix + "sheet.instructions", locale));
            data.setRightToLeft(rightToLeft);
            help.setRightToLeft(rightToLeft);

            Row header = data.createRow(0);
            Row helpHeader = help.createRow(0);
            cell(helpHeader, 0, message(prefix + "instructions.column", locale), title);
            cell(helpHeader, 1, message(prefix + "instructions.required", locale), title);
            cell(helpHeader, 2, message(prefix + "instructions.format", locale), title);

            int index = 0;
            for (ImportField field : type.fields()) {
                String name = message(prefix + "column." + field.name(), locale);
                cell(header, index, name, title);
                data.setColumnWidth(index, WIDTH);
                data.setDefaultColumnStyle(index, text);

                Row row = help.createRow(index + 1);
                cell(row, 0, name, null);
                cell(row, 1, message(prefix + (field.required() ? "instructions.yes" : "instructions.no"), locale),
                        null);
                cell(row, 2, message(prefix + "help." + field.name(), locale), null);

                List<String> values = dropDowns.get(field);
                if (values != null) {
                    dropDown(data, index, values.stream().map(key -> message(key, locale)).toList());
                }
                index++;
            }
            help.setColumnWidth(0, WIDTH);
            help.setColumnWidth(1, WIDTH / 2);
            help.setColumnWidth(2, 100 * 256);
            data.createFreezePane(0, 1);

            workbook.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException("Modele d'import impossible a construire", e);
        }
    }

    private static void dropDown(Sheet sheet, int column, List<String> values) {
        DataValidationHelper helper = sheet.getDataValidationHelper();
        CellRangeAddressList cells = new CellRangeAddressList(1, SheetConsumer.MAX_DATA_ROWS, column, column);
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
        return messages.getMessage(key, null, locale);
    }
}
