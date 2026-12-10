package ma.agencysuite.shared.antivirus;

import java.util.Objects;

/** Verdict de l'antivirus : sain, ou infecté (avec le nom de la signature). */
public sealed interface ScanResult {

    /** L'antivirus a répondu {@code OK} : aucune signature ne correspond. */
    record Clean() implements ScanResult {
    }

    /**
     * L'antivirus a répondu {@code <signature> FOUND}.
     *
     * <p>Les piles de {@code deploy/} activent {@code AlertExceedsMax} : un fichier qui dépasse une limite de ClamAV
     * (taille, taille cumulée après décompression, imbrication d'archives) n'est jamais déclaré sain faute d'avoir pu
     * être analysé en entier, il est signalé {@code Heuristics.Limits.Exceeded.<limite>} : un verdict infecté comme
     * un autre, donc la quarantaine.
     *
     * @param signature nom de la signature détectée (par exemple {@code Eicar-Signature}) : un code
     *        technique, pas une donnée personnelle ; nettoyé des caractères de contrôle, 200 caractères au plus
     */
    record Infected(String signature) implements ScanResult {

        public Infected {
            Objects.requireNonNull(signature, "signature");
        }
    }

    ScanResult CLEAN = new Clean();

    default boolean isClean() {
        return this instanceof Clean;
    }
}
