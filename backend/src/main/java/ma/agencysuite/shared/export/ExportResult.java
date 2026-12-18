package ma.agencysuite.shared.export;

import java.util.List;

/**
 * Resultat d'une demande d'export d'une liste (US-305) : toutes les lignes que la liste de l'ecran donnerait pour les
 * memes filtres et le meme tri, ou le nombre de lignes si elles depassent la limite (rien n'est alors lu de plus).
 */
public sealed interface ExportResult<T> {

    /** Les lignes, dans l'ordre de la liste. */
    record Rows<T>(List<T> rows) implements ExportResult<T> {
        public Rows {
            rows = List.copyOf(rows);
        }
    }

    /** Plus de lignes que la limite ; {@code total} est le nombre de lignes de la liste filtree. */
    record TooLarge<T>(long total) implements ExportResult<T> {
    }
}
