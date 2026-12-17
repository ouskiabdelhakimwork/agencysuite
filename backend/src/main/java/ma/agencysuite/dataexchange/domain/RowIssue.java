package ma.agencysuite.dataexchange.domain;

/**
 * Erreur ou avertissement d'une ligne.
 *
 * @param field nom d'un {@link CustomerImportField}, ou {@code null} pour la ligne entiere
 * @param code code stable, jamais la valeur
 */
public record RowIssue(String field, String code) {
}
