package ma.agencysuite.dataexchange.infrastructure;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import ma.agencysuite.dataexchange.domain.RejectionReason;

/**
 * Lignes d'un fichier, communes au classeur et au CSV : la premiere ligne non vide donne les titres, les lignes
 * entierement vides sont ignorees, et les limites de lignes et de colonnes sont appliquees pendant la lecture.
 */
final class RowCollector {

    /** Longueur maximale d'une cellule : celle d'Excel. */
    private static final int MAX_CELL_LENGTH = 32_767;

    private final SheetConsumer consumer;
    private boolean headerSeen;
    private int dataRows;

    RowCollector(SheetConsumer consumer) {
        this.consumer = consumer;
    }

    /** @param cells cellules de la ligne, vides comprises ; {@code rowNumber} : numero dans le fichier, a partir de 1 */
    void row(int rowNumber, List<String> cells) {
        row(rowNumber, cells, Map.of());
    }

    /** @param dates dates des cellules au format date, par index de colonne */
    void row(int rowNumber, List<String> cells, Map<Integer, LocalDate> dates) {
        // Avant tout parcours : une meme chaine partagee peut etre reprise par des centaines de milliers de cellules
        for (String cell : cells) {
            if (cell.length() > MAX_CELL_LENGTH) {
                throw new RejectedContentException(RejectionReason.FILE_UNREADABLE);
            }
        }
        List<String> trimmed = new ArrayList<>(cells);
        while (!trimmed.isEmpty() && trimmed.getLast().isBlank()) {
            trimmed.removeLast();
        }
        if (trimmed.isEmpty()) {
            return;
        }
        if (trimmed.size() > SheetConsumer.MAX_COLUMNS) {
            throw new RejectedContentException(RejectionReason.TOO_MANY_COLUMNS);
        }
        if (!headerSeen) {
            headerSeen = true;
            consumer.header(trimmed);
            return;
        }
        if (++dataRows > SheetConsumer.MAX_DATA_ROWS) {
            throw new RejectedContentException(RejectionReason.TOO_MANY_ROWS);
        }
        consumer.row(rowNumber, trimmed, Map.copyOf(dates));
    }

    void finish() {
        if (dataRows == 0) {
            throw new RejectedContentException(RejectionReason.NO_DATA_ROWS);
        }
    }
}
