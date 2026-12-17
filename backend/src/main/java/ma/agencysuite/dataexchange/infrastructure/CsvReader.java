package ma.agencysuite.dataexchange.infrastructure;

import java.io.IOException;
import java.io.StringReader;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import ma.agencysuite.dataexchange.domain.RejectionReason;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.springframework.stereotype.Component;

/** Lecture d'un CSV en UTF-8, separateur {@code ;} ou {@code ,} determine sur la ligne de titres. */
@Component
public class CsvReader {

    public void read(byte[] content, SheetConsumer consumer) {
        String text = FormatDetector.decode(content);
        CSVFormat format = CSVFormat.RFC4180.builder().setDelimiter(separatorOf(text)).get();
        RowCollector rows = new RowCollector(consumer);
        try (CSVParser parser = format.parse(new StringReader(text))) {
            int rowNumber = 0;
            for (CSVRecord record : parser) {
                rowNumber++;
                List<String> cells = new ArrayList<>(record.size());
                record.forEach(cells::add);
                rows.row(rowNumber, cells);
            }
        } catch (RejectedContentException e) {
            throw e;
        } catch (IOException | UncheckedIOException | IllegalStateException e) {
            // Guillemets non fermes ou mal places ; le message peut citer le fichier, il n'est jamais repris
            throw new RejectedContentException(RejectionReason.FILE_UNREADABLE);
        }
        rows.finish();
    }

    /** Separateur present hors guillemets sur la premiere ligne non vide ; les deux a la fois : ambigu. */
    private static char separatorOf(String text) {
        boolean quoted = false;
        boolean semicolon = false;
        boolean comma = false;
        boolean content = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '"') {
                quoted = !quoted;
                content = true;
            } else if (!quoted && (c == '\n' || c == '\r')) {
                if (content) {
                    break;
                }
            } else {
                semicolon |= !quoted && c == ';';
                comma |= !quoted && c == ',';
                content |= !Character.isWhitespace(c);
            }
        }
        if (semicolon && comma) {
            throw new RejectedContentException(RejectionReason.CSV_SEPARATOR_AMBIGUOUS);
        }
        return comma ? ',' : ';';
    }
}
