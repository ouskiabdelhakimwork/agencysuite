package ma.agencysuite.dataexchange.application;

import ma.agencysuite.dataexchange.domain.RejectionReason;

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

    /** L'etat de l'import ne permet plus l'abandon : 409 import-not-cancellable. */
    public static class NotCancellable extends ImportException {
        public NotCancellable() {
            super("Import non abandonnable");
        }
    }
}
