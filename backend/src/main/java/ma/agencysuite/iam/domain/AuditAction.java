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
    FILE_INFECTED,
    /** Fichier renomme (module files, via AuditableEvent ; entityType FILE ; details vides ; jamais le nom). */
    FILE_RENAMED,
    /**
     * Fichier deplace (module files, via AuditableEvent ; entityType FILE ; details : from et to, identifiants des
     * dossiers ; sensitive, vrai si le fichier est devenu sensible en entrant dans un dossier sensible).
     */
    FILE_MOVED,
    /** Fichier mis a la corbeille (module files, via AuditableEvent ; entityType FILE ; details vides ; jamais le nom). */
    FILE_DELETED,
    /**
     * Fichier sorti de la corbeille (module files, via AuditableEvent ; entityType FILE ; details : folder, identifiant
     * du dossier ou le fichier a ete remis, et renamed, vrai si un suffixe a ete ajoute a son nom).
     */
    FILE_RESTORED,
    /**
     * Fichier efface definitivement apres sa duree en corbeille (module files, via AuditableEvent, acteur systeme ;
     * entityType FILE ; details : contentType, code du type detecte).
     */
    FILE_PURGED,
    /** Relance d'une analyse antivirus demandee (module files, via AuditableEvent ; entityType FILE ; details vides). */
    FILE_RESCAN_REQUESTED,
    /** Dossier cree (module files, via AuditableEvent ; entityType FOLDER ; details : workspaceType, parent). */
    FOLDER_CREATED,
    /** Dossier renomme (module files, via AuditableEvent ; entityType FOLDER ; details vides ; jamais le nom). */
    FOLDER_RENAMED,
    /** Dossier deplace (module files, via AuditableEvent ; entityType FOLDER ; details : from et to, identifiants). */
    FOLDER_MOVED,
    /**
     * Dossier supprime (module files, via AuditableEvent ; entityType FOLDER ; details : workspaceType et
     * trashedFilesReassigned, nombre de fichiers de la corbeille rattaches au dossier Divers ou Identite, avec
     * reassignedTo, identifiant de ce dossier, s'il y en avait).
     */
    FOLDER_DELETED,
    /**
     * Couleurs de l'identité visuelle modifiées ou remises au thème du produit (module platform, via AuditableEvent ;
     * entityType AGENCY ; details : oldPrimary, oldSecondary, newPrimary, newSecondary en #RRGGBB, ou DEFAULT pour le
     * thème du produit). Auteur : le gérant, ou l'éditeur depuis le back-office.
     */
    AGENCY_BRANDING_UPDATED,
    /**
     * Logo de l'agence déposé (module platform, via AuditableEvent ; entityType AGENCY ; details : version). Jamais le
     * contenu ni le nom du fichier déposé.
     */
    AGENCY_LOGO_UPDATED,
    /** Logo de l'agence retiré (module platform, via AuditableEvent ; entityType AGENCY ; details : version). */
    AGENCY_LOGO_REMOVED,
    /** Fichier d'import depose (module dataexchange ; entityType IMPORT ; details : type de fiche, format). */
    IMPORT_STARTED,
    /**
     * Fichier d'import refuse apres depot (acteur systeme ; details : type de fiche, code de refus et, s'il est
     * infecte, signature de l'antivirus, nom technique de la menace et non une donnee personnelle).
     */
    IMPORT_REJECTED,
    /** Import abandonne avant application (details : type de fiche). */
    IMPORT_CANCELLED,
    /** Import non applique arrive a expiration, fichier efface (acteur systeme ; details : type de fiche). */
    IMPORT_EXPIRED,
    /**
     * Import applique (module dataexchange ; auteur : celui de l'import ; details : type de fiche, rowsTotal,
     * rowsImported, rowsError, rowsSkipped).
     */
    IMPORT_APPLIED,
    /** Import en echec definitif (acteur systeme ; details : type de fiche, code, rowsImported). */
    IMPORT_FAILED,
    /**
     * Liste exportee en Excel (module dataexchange ; entityType EXPORT, entityId : la liste ; details : list, rows,
     * searchActive vrai/faux sans jamais le texte cherche, identityColumns vrai/faux). Un export refuse n'est pas
     * trace.
     */
    DATA_EXPORTED
}
