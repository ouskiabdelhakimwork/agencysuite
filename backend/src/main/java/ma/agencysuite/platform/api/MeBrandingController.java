package ma.agencysuite.platform.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.io.IOException;
import java.util.Arrays;
import ma.agencysuite.platform.application.AgencyBranding;
import ma.agencysuite.platform.application.AgencyScopeRequiredException;
import ma.agencysuite.platform.application.LogoNotFoundException;
import ma.agencysuite.shared.security.PermissionCode;
import ma.agencysuite.shared.security.RequiresPermission;
import ma.agencysuite.shared.tenant.AgencyId;
import ma.agencysuite.shared.tenant.TenantContext;
import ma.agencysuite.shared.tenant.TenantScope;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Identité visuelle de l'agence de l'utilisateur connecté (US-108) : couleurs et logo. L'agence vient du périmètre de la
 * requête, jamais d'un paramètre envoyé par le client. Lecture ouverte à tout utilisateur de l'agence ; modification
 * réservée à {@code settings.manage} (Gérant).
 */
@RestController
@RequestMapping("/api/v1/me/branding")
@Tag(name = "me", description = "Informations sur l'agence de l'utilisateur connecte")
class MeBrandingController {

    /** Cache d'un logo dont l'adresse porte sa version : un an, jamais partagé. */
    private static final String CACHE_VERSIONED = "private, max-age=31536000, immutable";
    private static final String CACHE_PRIVATE = "private";

    private final AgencyBranding branding;

    MeBrandingController(AgencyBranding branding) {
        this.branding = branding;
    }

    @GetMapping
    @Operation(summary = "Identité visuelle de l'agence courante : couleurs, couleurs de texte calculées, version du logo")
    @ApiResponse(responseCode = "200", description = "Identité visuelle (couleurs nulles = thème du produit)")
    @ApiResponse(responseCode = "403", description = "Aucune agence courante")
    BrandingResponse get() {
        return BrandingResponse.from(branding.view(currentAgency().value()));
    }

    @GetMapping("/logo")
    @Operation(summary = "Logo de l'agence courante (PNG)",
            description = "Content-Type image/png, X-Content-Type-Options nosniff, Cache-Control private (jamais public), "
                    + "ETag égal à la version. Avec ?v=<version courante> : max-age=31536000, immutable. "
                    + "Vary: Authorization, pour qu'un navigateur partagé ne serve jamais le logo d'une autre agence.")
    @ApiResponse(responseCode = "200", description = "Le logo, en PNG")
    @ApiResponse(responseCode = "304", description = "Logo inchangé (If-None-Match)")
    @ApiResponse(responseCode = "403", description = "Aucune agence courante")
    @ApiResponse(responseCode = "404", description = "L'agence n'a pas de logo")
    ResponseEntity<byte[]> logo(
            @Parameter(description = "Version courante du logo, pour un cache d'un an") @RequestParam(name = "v",
                    required = false) Integer version,
            @RequestHeader(name = HttpHeaders.IF_NONE_MATCH, required = false) String ifNoneMatch) {
        AgencyId agency = currentAgency();
        Integer current = branding.view(agency.value()).logoVersion();
        if (current == null) {
            throw new LogoNotFoundException();
        }
        if (matches(ifNoneMatch, current)) {
            return headers(ResponseEntity.status(HttpStatus.NOT_MODIFIED), current, current.equals(version)).build();
        }
        AgencyBranding.Logo logo = branding.logo();
        return headers(ResponseEntity.ok(), logo.version(), Integer.valueOf(logo.version()).equals(version))
                .contentType(MediaType.IMAGE_PNG)
                .body(logo.png());
    }

    @PutMapping("/colors")
    @RequiresPermission(PermissionCode.SETTINGS_MANAGE)
    @Operation(summary = "Fixer les couleurs de l'agence, ou les remettre au thème du produit (deux valeurs nulles)",
            description = "Réservé à la permission settings.manage. Les deux couleurs vont ensemble.")
    @ApiResponse(responseCode = "200", description = "Couleurs enregistrées (en majuscules) avec leurs couleurs de texte")
    @ApiResponse(responseCode = "400", description = "Format invalide (champ nommé) ou une seule couleur nulle")
    @ApiResponse(responseCode = "403", description = "Permission settings.manage absente")
    @ApiResponse(responseCode = "422", description = "Couleur principale trop claire (brand-color-too-light)")
    BrandingResponse putColors(@Valid @RequestBody BrandColorsRequest request) {
        return BrandingResponse.from(branding.updateColors(currentAgency().value(), request.primary(),
                request.secondary()));
    }

    @PutMapping(path = "/logo", consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    @RequiresPermission(PermissionCode.SETTINGS_MANAGE)
    @Operation(summary = "Déposer le logo de l'agence (corps brut, PNG ou JPEG)",
            description = "Corps de la requête = l'image, Content-Type: application/octet-stream, taille dans "
                    + "Content-Length (obligatoire, 1 Mio au plus). Le serveur reconnaît le type sur le contenu, lit "
                    + "les dimensions avant de décoder (64 à 4 096 pixels de côté), réduit dans 512 x 512, réécrit en PNG "
                    + "sans métadonnées, puis chiffre le résultat avec la clé de l'agence. Réservé à settings.manage.")
    @ApiResponse(responseCode = "200", description = "Logo enregistré ; la version du logo a augmenté")
    @ApiResponse(responseCode = "403", description = "Permission settings.manage absente")
    @ApiResponse(responseCode = "411", description = "Content-Length absent (length-required)")
    @ApiResponse(responseCode = "413", description = "Plus de 1 Mio (logo-too-large)")
    @ApiResponse(responseCode = "415", description = "Ni PNG ni JPEG (logo-type-rejected), ou Content-Type autre que "
            + "application/octet-stream")
    @ApiResponse(responseCode = "422", description = "Dimensions refusées (logo-dimensions-rejected) ou image illisible "
            + "(logo-unreadable)")
    BrandingResponse putLogo(HttpServletRequest request) throws IOException {
        // Aucun @RequestBody ni multipart : le flux de la requête va tel quel au traitement borné en mémoire
        return BrandingResponse.from(branding.uploadLogo(request.getContentLengthLong(), request.getInputStream()));
    }

    @DeleteMapping("/logo")
    @RequiresPermission(PermissionCode.SETTINGS_MANAGE)
    @Operation(summary = "Supprimer le logo de l'agence (retour au logo du produit)",
            description = "Idempotent. Réservé à la permission settings.manage.")
    @ApiResponse(responseCode = "204", description = "L'agence n'a plus de logo")
    @ApiResponse(responseCode = "403", description = "Permission settings.manage absente")
    ResponseEntity<Void> deleteLogo() {
        branding.removeLogo();
        return ResponseEntity.noContent().build();
    }

    private static ResponseEntity.BodyBuilder headers(ResponseEntity.BodyBuilder builder, int version,
            boolean versionedUrl) {
        return builder
                .eTag(Integer.toString(version))
                .header(HttpHeaders.CACHE_CONTROL, versionedUrl ? CACHE_VERSIONED : CACHE_PRIVATE)
                .header(HttpHeaders.VARY, HttpHeaders.AUTHORIZATION)
                .header("X-Content-Type-Options", "nosniff");
    }

    /** {@code If-None-Match} : liste d'étiquettes (faibles ou fortes) ou {@code *}. */
    private static boolean matches(String ifNoneMatch, int version) {
        if (ifNoneMatch == null || ifNoneMatch.isBlank()) {
            return false;
        }
        String etag = "\"" + version + "\"";
        return Arrays.stream(ifNoneMatch.split(","))
                .map(String::strip)
                .map(candidate -> candidate.startsWith("W/") ? candidate.substring(2) : candidate)
                .anyMatch(candidate -> candidate.equals("*") || candidate.equals(etag));
    }

    private static AgencyId currentAgency() {
        return TenantContext.current()
                .filter(TenantScope.Agency.class::isInstance)
                .map(scope -> ((TenantScope.Agency) scope).agencyId())
                .orElseThrow(AgencyScopeRequiredException::new);
    }
}
