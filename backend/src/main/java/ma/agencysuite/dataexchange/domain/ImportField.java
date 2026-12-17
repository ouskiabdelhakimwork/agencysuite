package ma.agencysuite.dataexchange.domain;

import java.util.List;

/**
 * Champ qu'une colonne peut alimenter, pour un type de fiche. Implemente par une enumeration par type, dans l'ordre du
 * modele. {@code aliases} : variantes courantes de titres, en plus des titres du modele dans les trois langues
 * (comparaison sans accents, casse ni ponctuation).
 */
public interface ImportField {

    /** Code stable du champ (nom de la constante). */
    String name();

    boolean required();

    List<String> aliases();

    /** Texte sur plusieurs lignes : retours a la ligne et tabulations gardes. */
    default boolean multiline() {
        return false;
    }

    /** Reserve a la permission {@code identity.read} (RG-14). */
    default boolean identity() {
        return false;
    }
}
