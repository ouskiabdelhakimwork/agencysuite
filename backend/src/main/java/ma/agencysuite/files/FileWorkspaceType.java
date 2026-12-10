package ma.agencysuite.files;

/**
 * Type d'espace de fichiers : ce a quoi les dossiers sont rattaches. Les espaces « dossier de voyage » et
 * « evenement » viendront avec leurs modules (etape 10).
 */
public enum FileWorkspaceType {

    /** Fiche d'un client (particulier ou entreprise), module crm. */
    CUSTOMER,
    /** Fiche d'un voyageur, module crm. */
    TRAVELER,
    /** Espace interne de l'agence (un seul par agence), gere par le module files. */
    INTERNAL
}
