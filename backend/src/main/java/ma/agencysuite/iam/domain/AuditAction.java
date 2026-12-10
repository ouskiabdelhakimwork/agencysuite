package ma.agencysuite.iam.domain;

/**
 * Actions tracees dans le journal d'audit. Stockees en VARCHAR(50) (colonne audit_log.action) :
 * ajouter une valeur ne demande pas de migration (pas de contrainte CHECK, la liste grandit a
 * chaque etape).
 */
public enum AuditAction {
    AGENCY_CREATED,
    MODULE_ENABLED,
    MODULE_DISABLED,
    USER_LOGGED_IN,
    /** Organization Keycloak de l'agence creee (premiere invitation ou rattachement du gerant). */
    ORGANIZATION_PROVISIONED,
    USER_INVITED,
    /** Premiere connexion d'un utilisateur invite : INVITED &rarr; ACTIVE. */
    USER_ACTIVATED,
    INVITATION_RESENT,
    ROLE_ASSIGNED,
    ROLE_REVOKED,
    USER_DISABLED,
    USER_ENABLED,
    /** Client archive (module crm, via AuditableEvent). */
    CUSTOMER_ARCHIVED,
    /** Client restaure (module crm, via AuditableEvent). */
    CUSTOMER_RESTORED,
    /** Voyageur archive (module crm, via AuditableEvent ; details vides). */
    TRAVELER_ARCHIVED,
    /** Voyageur restaure (module crm, via AuditableEvent ; details vides). */
    TRAVELER_RESTORED,
    /** Fournisseur archive (module supplier, via AuditableEvent ; details : type). */
    SUPPLIER_ARCHIVED,
    /** Fournisseur restaure (module supplier, via AuditableEvent ; details : type). */
    SUPPLIER_RESTORED,
    /** Prestation archivee (module supplier, via AuditableEvent ; details : type). */
    PRODUCT_ARCHIVED,
    /** Prestation restauree (module supplier, via AuditableEvent ; details : type). */
    PRODUCT_RESTORED,
    /**
     * Statut d'une demande change (module crm, via AuditableEvent ; entityType REQUEST ; details :
     * from, to, et lostReason pour LOST, en code).
     */
    REQUEST_STATUS_CHANGED,
    /**
     * Crypto-destruction des cles de donnees de l'agence (shared.crypto, via AuditableEvent ; entityType
     * AGENCY_KEY ; details : keys, nombre de cles detruites).
     */
    AGENCY_KEYS_DESTROYED,
    /**
     * Fichier depose (module files, via AuditableEvent ; entityType FILE ; details : workspaceType, contentType,
     * en codes ; jamais le nom du fichier).
     */
    FILE_UPLOADED,
    /** Fichier telecharge (module files, via AuditableEvent ; entityType FILE ; details vides ; jamais le nom). */
    FILE_DOWNLOADED,
    /**
     * Fichier declare infecte par l'antivirus (module files, via AuditableEvent, acteur systeme ; entityType FILE ;
     * details : signature, nom technique de la menace).
     */
    FILE_INFECTED
}
