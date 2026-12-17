package ma.agencysuite.dataexchange.application;

import java.util.List;
import ma.agencysuite.dataexchange.domain.RejectionReason;
import ma.agencysuite.shared.security.PermissionCode;

/** Erreur metier du module, traduite en problem+json. Aucun message ne contient de valeur ni de nom de fichier. */
public abstract class ImportException extends RuntimeException {

    protected ImportException(String message) {
        super(message);
    }

    /** Import inconnu dans l'agence courante : 404 not-found. */
    public static class NotFound extends ImportException {
        public NotFound() {
            super("Import introuvable");
        }
    }

    /** Permission en plus de data.import : 403 permission-denied, comme la garde {@code @RequiresPermission}. */
    public static class PermissionRequired extends ImportException {
        private final PermissionCode permission;

        public PermissionRequired(PermissionCode permission) {
            super("Permission requise : " + permission.code());
            this.permission = permission;
        }

        public PermissionCode getPermission() {
            return permission;
        }
    }

    /** {@code Content-Length} absent : 411 length-required. */
    public static class LengthRequired extends ImportException {
        public LengthRequired() {
            super("Content-Length requis");
        }
    }

    /** Fichier plus gros que la limite : 413 file-too-large. */
    public static class TooLarge extends ImportException {
        private final long maxBytes;

        public TooLarge(long maxBytes) {
            super("Fichier plus gros que la limite");
            this.maxBytes = maxBytes;
        }

        public long getMaxBytes() {
            return maxBytes;
        }
    }

    /** Fichier refuse au depot : 415, avec le code de la raison. */
    public static class Rejected extends ImportException {
        private final RejectionReason reason;

        public Rejected(RejectionReason reason) {
            super(reason.code());
            this.reason = reason;
        }

        public RejectionReason getReason() {
            return reason;
        }
    }

    /** L'etat de l'import ne permet pas cette action : 409 import-invalid-state. */
    public static class InvalidState extends ImportException {
        public InvalidState() {
            super("Etat de l'import incompatible");
        }
    }

    /** Correspondance impossible (nombre de colonnes, champ inconnu ou pris deux fois) : 400. */
    public static class InvalidMapping extends ImportException {
        public InvalidMapping() {
            super("Correspondance invalide");
        }
    }

    /** Champs obligatoires sans colonne : 400 import-mapping-missing-required, avec leurs codes. */
    public static class MissingRequiredFields extends ImportException {
        private final transient List<String> fields;

        public MissingRequiredFields(List<String> fields) {
            super("Champs obligatoires sans colonne");
            this.fields = List.copyOf(fields);
        }

        public List<String> getFields() {
            return fields;
        }
    }

    /** Colonne associee a un champ reserve a identity.read : 400 import-field-not-allowed, avec les codes. */
    public static class FieldNotAllowed extends ImportException {
        private final transient List<String> fields;

        public FieldNotAllowed(List<String> fields) {
            super("Champs non permis");
            this.fields = List.copyOf(fields);
        }

        public List<String> getFields() {
            return fields;
        }
    }

    /** Seul l'auteur du depot choisit la correspondance et confirme : 403 import-not-owner. */
    public static class NotOwner extends ImportException {
        public NotOwner() {
            super("Import depose par un autre utilisateur");
        }
    }

    /** Ligne a forcer qui n'est pas un doublon de cet import : 400. */
    public static class InvalidForceRows extends ImportException {
        public InvalidForceRows() {
            super("Lignes a forcer invalides");
        }
    }

    /** L'etat de l'import ne permet plus l'abandon : 409 import-not-cancellable. */
    public static class NotCancellable extends ImportException {
        public NotCancellable() {
            super("Import non abandonnable");
        }
    }
}
