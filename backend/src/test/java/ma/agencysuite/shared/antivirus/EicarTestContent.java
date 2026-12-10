package ma.agencysuite.shared.antivirus;

import java.nio.charset.StandardCharsets;

/**
 * Chaîne de test EICAR (inoffensive, reconnue par tous les antivirus), <b>construite en mémoire</b> au moment du
 * test à partir de deux moitiés : elle n'est jamais écrite sur disque ni versionnée telle quelle, car l'antivirus
 * du poste (Windows) mettrait le fichier en quarantaine, voire bloquerait le build.
 *
 * <p>Les deux moitiés sont des constantes distinctes et la concaténation se fait à l'exécution, par
 * {@link StringBuilder} : le compilateur ne peut pas les fusionner en un seul littéral dans le fichier
 * {@code .class} (il le ferait pour {@code "a" + "b"}). Ne jamais journaliser ce contenu, ne jamais le recopier
 * d'un seul tenant dans un fichier (le test {@code EicarNeverOnDiskTest} le vérifie sur les sources et la
 * documentation).
 */
public final class EicarTestContent {

    private static final String FIRST_HALF = "X5O!P%@AP[4\\PZX54(P^)7CC)7}$EICAR-STAN";
    private static final String SECOND_HALF = "DARD-ANTIVIRUS-TEST-FILE!$H+H*";

    private EicarTestContent() {
    }

    /** Le contenu complet, en mémoire seulement. */
    public static byte[] bytes() {
        return new StringBuilder(FIRST_HALF).append(SECOND_HALF).toString().getBytes(StandardCharsets.US_ASCII);
    }

    /** Le motif reconnaissable par un antivirus (ou par un test de garde), en mémoire seulement. */
    static String fullString() {
        return new StringBuilder(FIRST_HALF).append(SECOND_HALF).toString();
    }
}
