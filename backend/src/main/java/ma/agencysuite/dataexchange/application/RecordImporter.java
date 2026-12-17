package ma.agencysuite.dataexchange.application;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import ma.agencysuite.dataexchange.domain.ImportEntityType;
import ma.agencysuite.dataexchange.domain.ImportField;
import ma.agencysuite.dataexchange.domain.RowIssue;

/**
 * Ce qu'un type de fiche apporte au moteur d'import : une ligne preparee (valeurs, doublons, creation) et les fiches
 * existantes. Les regles des champs sont celles du module proprietaire de la fiche.
 */
interface RecordImporter {

    /** Issue d'une creation. */
    sealed interface Outcome {
    }

    record Imported(UUID id) implements Outcome {
    }

    /** Rien n'a ete cree : la transaction de la ligne doit etre annulee. */
    record Refused(List<RowIssue> issues) implements Outcome {
    }

    /**
     * Ligne preparee, dans le perimetre d'agence et avec l'utilisateur courant de l'appelant.
     *
     * @param duplicateKeys criteres normalises, pour les doublons internes au fichier ; vide si la ligne a des erreurs
     * @param existing fiches de l'agence qui partagent un critere
     * @param create creation, avec {@code true} pour creer malgre un doublon probable
     */
    record Prepared(List<RowIssue> errors, List<RowIssue> warnings, List<String> duplicateKeys,
            Supplier<List<UUID>> existing, Function<Boolean, Outcome> create) {
    }

    String POSSIBLE_DUPLICATE = "possible-duplicate";

    ImportEntityType type();

    /**
     * @param values valeurs gardees ({@link RowValues#clean})
     * @param importer auteur de l'import
     * @param cellErrors erreurs deja trouvees sur les cellules
     */
    Prepared prepare(Map<String, String> values, UUID importer, List<RowIssue> cellErrors);

    /** Fiches non archivees de l'agence parmi ces identifiants. */
    List<ExistingRecord> records(Collection<UUID> ids);

    /** Listes deroulantes du modele : par champ, les cles de traduction des libelles. */
    Map<ImportField, List<String>> dropDowns();
}
