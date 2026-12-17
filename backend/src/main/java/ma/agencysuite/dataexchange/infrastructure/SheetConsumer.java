package ma.agencysuite.dataexchange.infrastructure;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/** Recoit les lignes lues. Les valeurs sont brutes : le nettoyage revient a l'appelant. */
public interface SheetConsumer {

    int MAX_DATA_ROWS = 10_000;
    int MAX_COLUMNS = 50;

    void header(List<String> titles);

    void row(int rowNumber, List<String> cells);

    /**
     * @param dates par index de colonne, la date des cellules Excel au format date ({@code cells} garde leur nombre
     *        brut) ; toujours vide pour un CSV
     */
    default void row(int rowNumber, List<String> cells, Map<Integer, LocalDate> dates) {
        row(rowNumber, cells);
    }
}
