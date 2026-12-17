package ma.agencysuite.dataexchange.infrastructure;

import ma.agencysuite.dataexchange.domain.RejectionReason;

/** Contenu refuse. Le message ne contient que le code : jamais une valeur ni un nom. */
public class RejectedContentException extends RuntimeException {

    private final RejectionReason reason;

    public RejectedContentException(RejectionReason reason) {
        super(reason.code());
        this.reason = reason;
    }

    public RejectionReason getReason() {
        return reason;
    }
}
