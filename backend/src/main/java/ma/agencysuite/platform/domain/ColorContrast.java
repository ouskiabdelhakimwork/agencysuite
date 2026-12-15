package ma.agencysuite.platform.domain;

import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Couleurs de l'identité visuelle d'une agence (US-108) : format {@code #RRGGBB}, luminance relative et contraste
 * selon la formule WCAG 2.x, couleur de texte à poser dessus. Classe pure, sans état : le serveur est la référence,
 * l'écran « Identité visuelle » (lot 4b) en garde une copie TypeScript commentée comme telle, avec les mêmes cas
 * de test.
 *
 * <p>Formule (WCAG 2.x, « relative luminance » et « contrast ratio ») : chaque canal sRGB {@code c} (0 à 1) devient
 * {@code c / 12,92} s'il est inférieur ou égal à 0,04045, sinon {@code ((c + 0,055) / 1,055) ^ 2,4} ; la luminance
 * est {@code 0,2126 R + 0,7152 G + 0,0722 B} ; le contraste de deux luminances {@code L1 >= L2} est
 * {@code (L1 + 0,05) / (L2 + 0,05)}.
 */
public final class ColorContrast {

    public static final String WHITE = "#FFFFFF";
    public static final String BLACK = "#000000";

    /** Contraste minimal d'une couleur principale sur fond blanc (boutons, liens, éléments actifs). */
    public static final double MIN_PRIMARY_CONTRAST_ON_WHITE = 3.0;

    private static final Pattern FORMAT = Pattern.compile("^#[0-9A-Fa-f]{6}$");

    private ColorContrast() {
    }

    /** La couleur en majuscules si elle est au format {@code #RRGGBB} (casse libre), sinon vide. */
    public static Optional<String> normalize(String value) {
        if (value == null || !FORMAT.matcher(value).matches()) {
            return Optional.empty();
        }
        return Optional.of(value.toUpperCase(Locale.ROOT));
    }

    /** Luminance relative (0 pour le noir, 1 pour le blanc) d'une couleur {@code #RRGGBB}. */
    public static double relativeLuminance(String hex) {
        int rgb = parse(hex);
        return 0.2126 * linear((rgb >> 16) & 0xFF) + 0.7152 * linear((rgb >> 8) & 0xFF) + 0.0722 * linear(rgb & 0xFF);
    }

    /** Contraste de deux couleurs, de 1 (identiques) à 21 (noir sur blanc), dans n'importe quel ordre. */
    public static double contrastRatio(String hexA, String hexB) {
        double a = relativeLuminance(hexA);
        double b = relativeLuminance(hexB);
        return (Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05);
    }

    /**
     * Couleur du texte posé sur {@code background} : {@link #WHITE} ou {@link #BLACK}, celle qui donne le plus grand
     * contraste (le blanc en cas d'égalité). Le meilleur des deux est toujours d'au moins 4,58 pour 1.
     */
    public static String textColorOn(String background) {
        return contrastRatio(background, WHITE) >= contrastRatio(background, BLACK) ? WHITE : BLACK;
    }

    /** Vrai si la couleur reste lisible sur fond blanc (contraste d'au moins {@value #MIN_PRIMARY_CONTRAST_ON_WHITE}). */
    public static boolean isReadableOnWhite(String hex) {
        return contrastRatio(hex, WHITE) >= MIN_PRIMARY_CONTRAST_ON_WHITE;
    }

    private static double linear(int channel) {
        double c = channel / 255.0;
        return c <= 0.04045 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
    }

    private static int parse(String hex) {
        if (hex == null || !FORMAT.matcher(hex).matches()) {
            throw new IllegalArgumentException("Couleur attendue au format #RRGGBB");
        }
        return Integer.parseInt(hex.substring(1), 16);
    }
}
