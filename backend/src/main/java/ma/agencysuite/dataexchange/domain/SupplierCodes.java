package ma.agencysuite.dataexchange.domain;

import java.util.List;

/**
 * Codes de la liste des types de fournisseur, pour le modele et la reconnaissance des libelles. La validite d'un code
 * reste celle de supplier ; un test verifie que chacun est accepte.
 */
public final class SupplierCodes {

    public static final List<String> TYPES = List.of("HOTEL", "RIAD", "TRANSPORT", "AIRLINE", "DMC", "RESTAURANT",
            "VENUE", "GUIDE", "ACTIVITY", "TECHNICAL", "INSURER", "OTHER");

    private SupplierCodes() {
    }
}
