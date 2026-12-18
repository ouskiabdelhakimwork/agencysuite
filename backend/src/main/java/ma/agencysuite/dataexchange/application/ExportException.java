package ma.agencysuite.dataexchange.application;

/** Refus d'un export de liste ; aucun message ne reprend une valeur de filtre. */
public abstract class ExportException extends RuntimeException {

    ExportException(String message) {
        super(message);
    }

    /** La liste filtree a plus de lignes que la limite : 422 {@code export-too-large}. */
    public static class TooLarge extends ExportException {

        private final long rows;
        private final int maxRows;

        public TooLarge(long rows, int maxRows) {
            super("Export trop volumineux");
            this.rows = rows;
            this.maxRows = maxRows;
        }

        public long getRows() {
            return rows;
        }

        public int getMaxRows() {
            return maxRows;
        }
    }

    /** Un autre export tient la place apres l'attente maximale : 503 {@code export-busy}. */
    public static class Busy extends ExportException {

        private final long retryAfterSeconds;

        public Busy(long retryAfterSeconds) {
            super("Un export est deja en cours");
            this.retryAfterSeconds = retryAfterSeconds;
        }

        public long getRetryAfterSeconds() {
            return retryAfterSeconds;
        }
    }
}
