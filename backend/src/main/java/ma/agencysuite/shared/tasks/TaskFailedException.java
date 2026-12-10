package ma.agencysuite.shared.tasks;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Échec d'une tentative signalé par un {@link TaskHandler}, avec un <b>code court</b> (majuscules, chiffres,
 * soulignés, 100 au plus) repris dans les journaux et dans {@code last_error_code}. Jamais un message libre : il
 * pourrait contenir une donnée personnelle ; le message de l'exception est d'ailleurs ignoré par la file.
 */
public class TaskFailedException extends RuntimeException {

    private static final Pattern CODE = Pattern.compile("[A-Z][A-Z0-9_]{0,99}");

    private final String code;

    public TaskFailedException(String code) {
        this(code, null);
    }

    public TaskFailedException(String code, Throwable cause) {
        super("Tache en echec : " + code, cause);
        Objects.requireNonNull(code, "code");
        if (!CODE.matcher(code).matches()) {
            throw new IllegalArgumentException("Code d'echec refuse (majuscules, chiffres et soulignes, 100 au plus)");
        }
        this.code = code;
    }

    public String code() {
        return code;
    }
}
