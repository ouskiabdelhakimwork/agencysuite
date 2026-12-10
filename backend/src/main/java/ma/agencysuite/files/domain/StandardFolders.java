package ma.agencysuite.files.domain;

import java.util.List;
import ma.agencysuite.files.FileWorkspaceType;

/**
 * Arborescence type creee a la premiere ouverture d'un espace. Les noms sont des <b>cles de traduction</b>
 * ({@code system_key}) : l'interface les affiche dans la langue de l'utilisateur. Un dossier type ne peut etre ni
 * renomme, ni deplace, ni supprime. Le dossier {@code IDENTITY} est sensible (permission {@code identity.read}).
 */
public final class StandardFolders {

    /** Cle du dossier des pieces d'identite (client et voyageur). */
    public static final String IDENTITY = "IDENTITY";

    /** Un dossier type : sa cle, et s'il est sensible. */
    public record Spec(String key, boolean sensitive) {
    }

    private static final List<Spec> CUSTOMER = List.of(new Spec(IDENTITY, true), new Spec("CONTRACTS", false),
            new Spec("INVOICES", false), new Spec("MISC", false));
    private static final List<Spec> TRAVELER = List.of(new Spec(IDENTITY, true), new Spec("VISAS", false),
            new Spec("MISC", false));
    private static final List<Spec> INTERNAL = List.of(new Spec("AGENCY", false), new Spec("TEMPLATES", false),
            new Spec("MISC", false));

    private StandardFolders() {
    }

    /** Dossiers types de ce type d'espace, dans l'ordre d'affichage. */
    public static List<Spec> of(FileWorkspaceType type) {
        return switch (type) {
            case CUSTOMER -> CUSTOMER;
            case TRAVELER -> TRAVELER;
            case INTERNAL -> INTERNAL;
        };
    }

    /** Rang d'affichage d'une cle de dossier type dans son espace (les dossiers non types viennent apres). */
    public static int rank(FileWorkspaceType type, String systemKey) {
        List<Spec> specs = of(type);
        for (int i = 0; i < specs.size(); i++) {
            if (specs.get(i).key().equals(systemKey)) {
                return i;
            }
        }
        return Integer.MAX_VALUE;
    }
}
