package ma.agencysuite.platform.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.UUID;
import ma.agencysuite.platform.application.AgencyBranding;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Back-office éditeur : identité visuelle d'une agence, <b>couleurs seulement</b> (US-108). Aucun appel de logo ici : le
 * chiffrement du logo utilise la clé de l'agence et exige un périmètre agence, que le back-office n'ouvre pas.
 *
 * <p>Réservé aux jetons du realm Keycloak "platform" (chaîne de sécurité du back-office, module iam), sans
 * {@code @RequiresPermission}, comme l'activation d'un module (US-102). Un utilisateur d'agence reçoit 403.
 */
@RestController
@RequestMapping("/api/v1/backoffice/agencies/{agencyId}/branding")
@Tag(name = "backoffice", description = "Back-office editeur : agences clientes et modules souscrits")
class BackofficeBrandingController {

    private final AgencyBranding branding;

    BackofficeBrandingController(AgencyBranding branding) {
        this.branding = branding;
    }

    @GetMapping
    @Operation(summary = "Identité visuelle d'une agence : couleurs, couleurs de texte calculées, version du logo (US-108)")
    @ApiResponse(responseCode = "200", description = "Identité visuelle de l'agence")
    @ApiResponse(responseCode = "404", description = "Agence inconnue")
    BrandingResponse get(@PathVariable UUID agencyId) {
        return BrandingResponse.from(branding.viewForBackoffice(agencyId));
    }

    @PutMapping("/colors")
    @Operation(summary = "Fixer les couleurs d'une agence, ou les remettre au thème du produit (deux valeurs nulles) (US-108)",
            description = "Touche cette agence et elle seule. Le logo ne se gère pas depuis le back-office.")
    @ApiResponse(responseCode = "200", description = "Couleurs enregistrées (en majuscules) avec leurs couleurs de texte")
    @ApiResponse(responseCode = "400", description = "Format invalide (champ nommé) ou une seule couleur nulle")
    @ApiResponse(responseCode = "404", description = "Agence inconnue")
    @ApiResponse(responseCode = "422", description = "Couleur principale trop claire (brand-color-too-light)")
    BrandingResponse putColors(@PathVariable UUID agencyId, @Valid @RequestBody BrandColorsRequest request) {
        return BrandingResponse.from(branding.updateColorsForBackoffice(agencyId, request.primary(),
                request.secondary()));
    }
}
