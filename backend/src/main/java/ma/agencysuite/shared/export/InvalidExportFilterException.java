package ma.agencysuite.shared.export;

/** Valeur de filtre inconnue dans une demande d'export (un code de type ou de statut) : 400, jamais la valeur. */
public class InvalidExportFilterException extends RuntimeException {

    private final String field;

    public InvalidExportFilterException(String field) {
        super("Filtre d'export invalide : " + field);
        this.field = field;
    }

    /** Nom du parametre de l'appel. */
    public String getField() {
        return field;
    }
}
