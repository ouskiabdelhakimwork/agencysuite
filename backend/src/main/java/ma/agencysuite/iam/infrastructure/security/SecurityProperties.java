package ma.agencysuite.iam.infrastructure.security;

import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Emetteurs Keycloak acceptes (adresses publiques, pas des secrets).
 *
 * @param agencyIssuer issuer exact du realm des agences ("agencysuite")
 * @param platformIssuer issuer exact du realm de l'editeur ("platform"), seul accepte sur le back-office
 * @param audience audience que tout jeton doit contenir (mapper d'audience des clients Keycloak)
 * @param agencyJwkSetUri adresse des cles publiques du realm des agences, facultative : vide, les cles
 *        sont lues sur {@code <agencyIssuer>/protocol/openid-connect/certs} ; renseignee (adresse interne
 *        au reseau Docker, ex. {@code http://keycloak:8080/realms/agencysuite/protocol/openid-connect/certs}),
 *        seules les cles sont lues a cette adresse, l'issuer et l'audience restent verifies
 * @param platformJwkSetUri idem pour le realm de l'editeur
 */
@Validated
@ConfigurationProperties("agencysuite.security")
public record SecurityProperties(
        @NotBlank String agencyIssuer,
        @NotBlank String platformIssuer,
        @NotBlank String audience,
        String agencyJwkSetUri,
        String platformJwkSetUri) {
}
