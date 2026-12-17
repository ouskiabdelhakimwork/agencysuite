package ma.agencysuite.dataexchange.domain;

import java.util.List;

/**
 * Codes des listes d'un client, pour le modele et la reconnaissance des libelles. La validite d'un code reste celle de
 * crm ; un test du modele verifie que chacun est accepte.
 */
public final class CustomerCodes {

    public static final List<String> TYPES = List.of("INDIVIDUAL", "COMPANY");
    public static final List<String> SOURCES = List.of("WEBSITE", "WHATSAPP", "PHONE", "EMAIL", "WALK_IN", "REFERRAL",
            "SOCIAL_MEDIA", "TRADE_SHOW", "OTHER");

    private CustomerCodes() {
    }
}
