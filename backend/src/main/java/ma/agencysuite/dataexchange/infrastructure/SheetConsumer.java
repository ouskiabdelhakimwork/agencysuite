package ma.agencysuite.dataexchange.infrastructure;

import java.util.List;

/** Recoit les lignes lues. Les valeurs sont brutes : le nettoyage revient a l'appelant. */
public interface SheetConsumer {

    int MAX_DATA_ROWS = 10_000;
    int MAX_COLUMNS = 50;

    void header(List<String> titles);

    void row(int rowNumber, List<String> cells);
}
