package ma.agencysuite.dataexchange.domain;

/**
 * Avancement d'un import. {@code UPLOADED} → {@code SCANNING} → {@code ANALYZING} → {@code MAPPING} →
 * {@code VALIDATING} → {@code READY} → {@code APPLYING} → {@code DONE} ; les autres sont des fins.
 */
public enum ImportStatus {
    UPLOADED,
    SCANNING,
    ANALYZING,
    MAPPING,
    VALIDATING,
    READY,
    APPLYING,
    DONE,
    REJECTED,
    FAILED,
    CANCELLED,
    EXPIRED;

    /** Abandon possible tant que l'application n'a pas commence. */
    public boolean isCancellable() {
        return switch (this) {
            case UPLOADED, SCANNING, ANALYZING, MAPPING, VALIDATING, READY -> true;
            case APPLYING, DONE, REJECTED, FAILED, CANCELLED, EXPIRED -> false;
        };
    }

    /** Etat final : l'expiration n'y change rien. */
    public boolean isFinal() {
        return switch (this) {
            case DONE, REJECTED, FAILED, CANCELLED, EXPIRED -> true;
            case UPLOADED, SCANNING, ANALYZING, MAPPING, VALIDATING, READY, APPLYING -> false;
        };
    }
}
