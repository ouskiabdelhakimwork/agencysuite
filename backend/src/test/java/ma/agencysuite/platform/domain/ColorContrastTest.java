package ma.agencysuite.platform.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Couleurs de l'identité visuelle (US-108) : format, luminance et contraste WCAG 2.x, couleur du texte, seuil de 3 pour 1
 * de la couleur principale. Mêmes cas que la copie TypeScript du lot 4b.
 */
class ColorContrastTest {

    @ParameterizedTest
    @ValueSource(strings = {"#1f5fad", "#1F5FAD", "#1f5FaD", "#000000", "#ffffff"})
    void acceptsAnyCaseAndStoresUpperCase(String value) {
        assertThat(ColorContrast.normalize(value)).hasValue(value.toUpperCase());
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"red", "#FFF", "FFFFFF", "#GGGGGG", " #AABBCC", "#AABBCC ", "#AABBCCDD", "#AABBC",
            "rgb(1,2,3)", "#AABBCG", "##AABBC"})
    void refusesAnyOtherFormat(String value) {
        assertThat(ColorContrast.normalize(value)).isEmpty();
    }

    @Test
    void luminanceOfBlackAndWhite() {
        assertThat(ColorContrast.relativeLuminance("#000000")).isZero();
        assertThat(ColorContrast.relativeLuminance("#FFFFFF")).isCloseTo(1.0, within(1e-9));
    }

    @Test
    void contrastOfBlackOnWhiteIs21AndOfIdenticalColoursIs1() {
        assertThat(ColorContrast.contrastRatio("#000000", "#FFFFFF")).isCloseTo(21.0, within(1e-9));
        assertThat(ColorContrast.contrastRatio("#FFFFFF", "#000000")).isCloseTo(21.0, within(1e-9));
        assertThat(ColorContrast.contrastRatio("#1F5FAD", "#1F5FAD")).isCloseTo(1.0, within(1e-9));
    }

    @Test
    void referenceValuesOfTheWcagFormula() {
        // Valeurs de référence connues : #767676 (4,54:1) est le gris le plus clair qui passe 4,5:1 sur blanc
        assertThat(ColorContrast.contrastRatio("#767676", "#FFFFFF")).isCloseTo(4.54, within(0.01));
        // Vert, rouge, bleu purs : poids 0,7152 / 0,2126 / 0,0722
        assertThat(ColorContrast.relativeLuminance("#00FF00")).isCloseTo(0.7152, within(1e-4));
        assertThat(ColorContrast.relativeLuminance("#FF0000")).isCloseTo(0.2126, within(1e-4));
        assertThat(ColorContrast.relativeLuminance("#0000FF")).isCloseTo(0.0722, within(1e-4));
    }

    @Test
    void textIsBlackOnLightColoursAndWhiteOnDarkOnes() {
        assertThat(ColorContrast.textColorOn("#FFFFFF")).isEqualTo(ColorContrast.BLACK);
        assertThat(ColorContrast.textColorOn("#F5E663")).isEqualTo(ColorContrast.BLACK);
        assertThat(ColorContrast.textColorOn("#000000")).isEqualTo(ColorContrast.WHITE);
        assertThat(ColorContrast.textColorOn("#10213A")).isEqualTo(ColorContrast.WHITE);
        assertThat(ColorContrast.textColorOn("#1F5FAD")).isEqualTo(ColorContrast.WHITE);
    }

    /** Sur un échantillon large (5 832 couleurs), le texte choisi est lisible (au moins 4,5:1) et le meilleur des deux. */
    @Test
    void textColourIsAlwaysReadableOnALargeSample() {
        int checked = 0;
        for (int r = 0; r <= 255; r += 15) {
            for (int g = 0; g <= 255; g += 15) {
                for (int b = 0; b <= 255; b += 15) {
                    String background = String.format("#%02X%02X%02X", r, g, b);
                    String text = ColorContrast.textColorOn(background);

                    double chosen = ColorContrast.contrastRatio(background, text);
                    double other = ColorContrast.contrastRatio(background,
                            text.equals(ColorContrast.WHITE) ? ColorContrast.BLACK : ColorContrast.WHITE);
                    assertThat(chosen).as(background).isGreaterThanOrEqualTo(4.5).isGreaterThanOrEqualTo(other);
                    checked++;
                }
            }
        }
        assertThat(checked).isEqualTo(18 * 18 * 18);
    }

    @Test
    void everyGreyOfTheScaleHasAReadableText() {
        for (int grey = 0; grey <= 255; grey++) {
            String background = String.format("#%02X%02X%02X", grey, grey, grey);
            assertThat(ColorContrast.contrastRatio(background, ColorContrast.textColorOn(background)))
                    .as(background).isGreaterThanOrEqualTo(4.5);
        }
    }

    /** Seuil de 3 pour 1 sur fond blanc : #949494 (3,03:1) passe, #959595 (2,99:1) est refusé. */
    @Test
    void primaryColourThresholdIsThreeToOneOnWhite() {
        assertThat(ColorContrast.contrastRatio("#949494", ColorContrast.WHITE)).isCloseTo(3.03, within(0.01));
        assertThat(ColorContrast.isReadableOnWhite("#949494")).isTrue();

        assertThat(ColorContrast.contrastRatio("#959595", ColorContrast.WHITE)).isCloseTo(2.99, within(0.01));
        assertThat(ColorContrast.isReadableOnWhite("#959595")).isFalse();
    }

    @Test
    void whiteIsTooLightAndBlackIsFineAsAPrimaryColour() {
        assertThat(ColorContrast.isReadableOnWhite("#FFFFFF")).isFalse();
        assertThat(ColorContrast.isReadableOnWhite("#FFFF00")).isFalse();
        assertThat(ColorContrast.isReadableOnWhite("#000000")).isTrue();
        assertThat(ColorContrast.isReadableOnWhite("#1F5FAD")).isTrue();
    }

    @Test
    void computingOnAMalformedColourIsAProgrammingError() {
        assertThatThrownBy(() -> ColorContrast.relativeLuminance("red")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ColorContrast.contrastRatio("#FFF", "#000000"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ColorContrast.textColorOn(null)).isInstanceOf(IllegalArgumentException.class);
    }
}
