package ma.agencysuite.dataexchange.domain;

/** Etat d'une ligne : de l'apercu ({@code VALID} a {@code DUPLICATE}) a l'application. */
public enum ImportRowStatus {
    VALID,
    /** Importable, avec un avertissement. */
    WARNING,
    ERROR,
    /** Doublon probable : importee seulement si elle est forcee. */
    DUPLICATE,
    IMPORTED,
    /** Doublon non force a la confirmation. */
    SKIPPED
}
