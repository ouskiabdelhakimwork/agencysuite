package ma.agencysuite.platform.api;

import io.swagger.v3.oas.annotations.media.Schema;
import ma.agencysuite.platform.application.AgencyBranding;

/**
 * Identité visuelle d'une agence (US-108). Les couleurs sont nulles tant que l'agence garde le thème du produit ;
 * la couleur de texte est calculée par le serveur ({@code #FFFFFF} ou {@code #000000}, la plus lisible sur la couleur).
 */
@Schema(description = "Identité visuelle de l'agence : couleurs, couleurs de texte calculées, version du logo")
record BrandingResponse(
        @Schema(description = "Couleur principale #RRGGBB (boutons, liens, éléments actifs), nulle = thème du produit",
                example = "#1F5FAD", nullable = true) String primary,
        @Schema(description = "Couleur du texte posé sur la principale : #FFFFFF ou #000000", nullable = true)
        String primaryText,
        @Schema(description = "Couleur secondaire #RRGGBB (fond du menu latéral), nulle = thème du produit",
                example = "#10213A", nullable = true) String secondary,
        @Schema(description = "Couleur du texte posé sur la secondaire : #FFFFFF ou #000000", nullable = true)
        String secondaryText,
        @Schema(description = "Version du logo (sert au cache : GET .../logo?v=<version>), nulle sans logo",
                nullable = true) Integer logoVersion) {

    static BrandingResponse from(AgencyBranding.View view) {
        return new BrandingResponse(view.primary(), view.primaryText(), view.secondary(), view.secondaryText(),
                view.logoVersion());
    }
}
