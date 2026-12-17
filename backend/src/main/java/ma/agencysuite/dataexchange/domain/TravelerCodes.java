package ma.agencysuite.dataexchange.domain;

import java.util.List;

/**
 * Codes des listes d'un voyageur, pour le modele et la reconnaissance des libelles. La validite d'un code reste celle
 * de crm ; un test verifie que chacun est accepte.
 */
public final class TravelerCodes {

    public static final List<String> GENDERS = List.of("FEMALE", "MALE", "UNSPECIFIED");

    private TravelerCodes() {
    }
}
