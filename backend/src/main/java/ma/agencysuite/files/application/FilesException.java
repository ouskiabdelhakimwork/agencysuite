package ma.agencysuite.files.application;

import ma.agencysuite.shared.security.PermissionCode;

/**
 * Erreur metier du module Fichiers, traduite en reponse problem+json par {@code FilesProblemHandler}. Le message
 * (pour les journaux) ne contient jamais de nom de fichier ni de donnee personnelle et n'est jamais renvoye au client.
 * Les erreurs sont regroupees ici, en classes imbriquees : une par code de reponse.
 */
public abstract class FilesException extends RuntimeException {

    protected FilesException(String message) {
        super(message);
    }

    /** Dossier, fichier ou espace inconnu dans l'agence courante, ou invisible pour l'utilisateur : 404 not-found. */
    public static class NotFound extends FilesException {
        public NotFound() {
            super("Ressource introuvable");
        }
    }

    /** L'espace (client, voyageur) est archive : depot, renommage et deplacement refuses, 409 workspace-archived. */
    public static class WorkspaceArchived extends FilesException {
        public WorkspaceArchived() {
            super("Espace archive : ecriture refusee");
        }
    }

    /** Nom de fichier refuse (vide, trop long, caractere de controle, separateur de chemin) : 400 invalid-file-name. */
    public static class InvalidFileName extends FilesException {
        public InvalidFileName(String reason) {
            super("Nom de fichier refuse : " + reason);
        }
    }

    /** {@code Content-Length} absent : 411 length-required. */
    public static class LengthRequired extends FilesException {
        public LengthRequired() {
            super("Content-Length requis");
        }
    }

    /** Fichier plus gros que la limite (annonce ou constatee pendant la lecture) : 413 file-too-large. */
    public static class TooLarge extends FilesException {
        private final long maxBytes;

        public TooLarge(long maxBytes) {
            super("Fichier plus gros que la limite");
            this.maxBytes = maxBytes;
        }

        public long getMaxBytes() {
            return maxBytes;
        }
    }

    /** Quota de stockage du palier atteint : 413 storage-quota-exceeded. */
    public static class QuotaExceeded extends FilesException {
        public QuotaExceeded() {
            super("Quota de stockage atteint");
        }
    }

    /** Raison d'un refus de type de fichier (code technique renvoye dans la reponse). */
    public enum TypeRejection {
        /** Type absent de la liste blanche (SVG, HTML, executable, archive, ancien format Office...). */
        NOT_ALLOWED,
        /** Document Office avec macros (docm, xlsm). */
        MACROS,
        /** L'extension du nom ne correspond pas au type detecte sur le contenu. */
        EXTENSION_MISMATCH
    }

    /** Type detecte sur le contenu refuse : 415 file-type-rejected, avec la raison en code. */
    public static class TypeRejected extends FilesException {
        private final TypeRejection reason;

        public TypeRejected(TypeRejection reason) {
            super("Type de fichier refuse : " + reason);
            this.reason = reason;
        }

        public TypeRejection getReason() {
            return reason;
        }
    }

    /** Fichier non {@code CLEAN} (analyse en attente ou echouee) : jamais telechargeable, 409 file-quarantined. */
    public static class Quarantined extends FilesException {
        public Quarantined() {
            super("Fichier en quarantaine");
        }
    }

    /** Fichier infecte : contenu efface, 409 file-infected. */
    public static class Infected extends FilesException {
        public Infected() {
            super("Fichier infecte");
        }
    }

    /** Relance d'analyse d'un fichier qui n'est pas en {@code SCAN_FAILED} : 409 file-not-rescannable. */
    public static class NotRescannable extends FilesException {
        public NotRescannable() {
            super("Seul un fichier dont l'analyse a echoue peut etre relance");
        }
    }

    /** Action reservee a l'auteur du fichier ou a {@code files.manage} : 403 permission-denied. */
    public static class PermissionRequired extends FilesException {
        private final PermissionCode permission;

        public PermissionRequired(PermissionCode permission) {
            super("Permission " + permission.code() + " requise");
            this.permission = permission;
        }

        public PermissionCode getPermission() {
            return permission;
        }
    }
}
