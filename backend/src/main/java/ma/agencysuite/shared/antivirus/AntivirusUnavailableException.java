package ma.agencysuite.shared.antivirus;

import java.util.Objects;

/**
 * L'antivirus n'a pas rendu de verdict : injoignable, délai dépassé, coupure, réponse inattendue, erreur de
 * l'analyse ou contenu refusé pour sa taille. Le contenu doit rester en quarantaine ; la tentative peut être
 * rejouée plus tard (file de tâches).
 *
 * <p>Le message ne contient jamais le contenu, un nom de fichier ni la réponse brute de l'antivirus : seul
 * un {@linkplain #code() code} court, repris tel quel dans les journaux et dans {@code last_error_code}
 * des tâches.
 */
public class AntivirusUnavailableException extends RuntimeException {

    /** Codes possibles (lettres majuscules, chiffres et soulignés). */
    public static final String CONNECT_FAILED = "ANTIVIRUS_CONNECT_FAILED";
    public static final String TIMEOUT = "ANTIVIRUS_TIMEOUT";
    public static final String CONNECTION_LOST = "ANTIVIRUS_CONNECTION_LOST";
    public static final String PROTOCOL_ERROR = "ANTIVIRUS_PROTOCOL_ERROR";
    public static final String SCAN_ERROR = "ANTIVIRUS_SCAN_ERROR";
    public static final String SIZE_LIMIT_EXCEEDED = "ANTIVIRUS_SIZE_LIMIT_EXCEEDED";

    private final String code;

    public AntivirusUnavailableException(String code, Throwable cause) {
        super("Antivirus indisponible : " + Objects.requireNonNull(code, "code"), cause);
        this.code = code;
    }

    public AntivirusUnavailableException(String code) {
        this(code, null);
    }

    /** Code court de la cause, jamais un message de l'antivirus. */
    public String code() {
        return code;
    }
}
