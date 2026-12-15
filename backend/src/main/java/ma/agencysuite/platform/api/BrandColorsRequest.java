package ma.agencysuite.platform.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Pattern;

/**
 * Couleurs de l'identité visuelle. Les deux sont fixées ensemble, ou les deux sont nulles (retour au thème du produit).
 * Le format est contrôlé ici (400 {@code validation-failed}, champ nommé, valeur jamais renvoyée) ; la lisibilité de la
 * principale (422 {@code brand-color-too-light}) l'est par le cas d'usage.
 */
@Schema(description = "Couleurs de l'agence : les deux ensemble, ou les deux nulles pour revenir au thème du produit")
record BrandColorsRequest(
        @Pattern(regexp = "^#[0-9A-Fa-f]{6}$")
        @Schema(description = "Couleur principale #RRGGBB (casse libre, enregistrée en majuscules)",
                example = "#1F5FAD", nullable = true) String primary,
        @Pattern(regexp = "^#[0-9A-Fa-f]{6}$")
        @Schema(description = "Couleur secondaire #RRGGBB (casse libre, enregistrée en majuscules)",
                example = "#10213A", nullable = true) String secondary) {

    /** Une seule couleur nulle est refusée : les deux sont fixées ensemble, ou les deux remises au thème du produit. */
    @AssertTrue
    @Schema(hidden = true)
    boolean isColorsTogether() {
        return (primary == null) == (secondary == null);
    }
}
