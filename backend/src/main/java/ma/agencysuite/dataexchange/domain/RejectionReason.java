package ma.agencysuite.dataexchange.domain;

/**
 * Raison d'un refus de fichier : au depot (reponse problem+json) ou pendant une tache (champ {@code rejectionCode}).
 * Le code ne contient jamais de valeur du fichier.
 */
public enum RejectionReason {
    FILE_EMPTY("import-file-empty"),
    FORMAT_NOT_SUPPORTED("import-format-not-supported"),
    /** L'extension du nom ne correspond pas au contenu. */
    EXTENSION_MISMATCH("import-extension-mismatch"),
    XLS_NOT_SUPPORTED("xls-not-supported"),
    WORKBOOK_ENCRYPTED("workbook-encrypted"),
    WORKBOOK_WITH_MACROS("workbook-with-macros"),
    ARCHIVE_REFUSED("import-archive-refused"),
    CSV_ENCODING_UNSUPPORTED("csv-encoding-unsupported"),
    CSV_SEPARATOR_AMBIGUOUS("csv-separator-ambiguous"),
    FILE_UNREADABLE("import-file-unreadable"),
    NO_DATA_ROWS("import-no-data-rows"),
    TOO_MANY_ROWS("import-too-many-rows"),
    TOO_MANY_COLUMNS("import-too-many-columns"),
    INFECTED("import-file-infected"),
    SCAN_FAILED("import-scan-failed"),
    VALIDATION_FAILED("import-validation-failed"),
    APPLY_FAILED("import-apply-failed"),
    /** L'auteur de l'import n'est plus actif, n'a plus data.import ou le droit d'ecriture de la fiche. */
    IMPORTER_NOT_ALLOWED("importer-not-allowed");

    private final String code;

    RejectionReason(String code) {
        this.code = code;
    }

    public String code() {
        return code;
    }
}
