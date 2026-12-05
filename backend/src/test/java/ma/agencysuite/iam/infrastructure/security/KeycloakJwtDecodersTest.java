package ma.agencysuite.iam.infrastructure.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ma.agencysuite.LocalJwkServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidationException;

/**
 * Adresse des cles publiques : interne si elle est configuree (reseau Docker), sinon celle de
 * l'issuer. Dans les deux cas, l'issuer public et l'audience restent verifies. Aucun Keycloak :
 * cles et jetons de {@link LocalJwkServer}.
 */
class KeycloakJwtDecodersTest {

    /** Adresse publique, jamais contactee quand une adresse interne des cles est donnee. */
    private static final String PUBLIC_ISSUER = "https://keycloak.test/realms/agencysuite";
    private static final String AUDIENCE = "agencysuite-api";
    private static final String SUB = "f3b2c1d0-0000-4000-8000-000000000001";

    private LocalJwkServer keycloak;

    @AfterEach
    void stopServer() {
        if (keycloak != null) {
            keycloak.close();
        }
    }

    @Test
    void readsTheKeysAtTheInternalAddressAndAcceptsATokenOfThePublicIssuer() {
        keycloak = new LocalJwkServer("/realms/agencysuite/protocol/openid-connect/certs");
        JwtDecoder decoder = KeycloakJwtDecoders.forRealm(PUBLIC_ISSUER, keycloak.jwkSetUri(), AUDIENCE);

        Jwt jwt = decoder.decode(keycloak.token(PUBLIC_ISSUER, AUDIENCE, SUB, claims -> { }));

        assertThat(jwt.getSubject()).isEqualTo(SUB);
        assertThat(jwt.getIssuer()).hasToString(PUBLIC_ISSUER);
        assertThat(keycloak.requests()).isEqualTo(1);
    }

    @Test
    void stillRefusesATokenOfAnotherIssuerWithTheInternalAddress() {
        keycloak = new LocalJwkServer("/internal/certs");
        JwtDecoder decoder = KeycloakJwtDecoders.forRealm(PUBLIC_ISSUER, keycloak.jwkSetUri(), AUDIENCE);
        // Bien signe par la cle du realm, mais emis pour une autre adresse (ex. l'adresse interne).
        String internalIssuer = keycloak.baseUrl() + "/realms/agencysuite";
        String platformIssuer = "https://keycloak.test/realms/platform";

        assertThatThrownBy(() -> decoder.decode(keycloak.token(internalIssuer, AUDIENCE, SUB, claims -> { })))
                .isInstanceOf(JwtValidationException.class)
                .hasMessageContaining("iss");
        assertThatThrownBy(() -> decoder.decode(keycloak.token(platformIssuer, AUDIENCE, SUB, claims -> { })))
                .isInstanceOf(JwtValidationException.class);
        assertThatThrownBy(() -> decoder.decode(keycloak.token(PUBLIC_ISSUER, "account", SUB, claims -> { })))
                .isInstanceOf(JwtValidationException.class);
    }

    @Test
    void readsTheKeysAtTheIssuerAddressWhenNoInternalAddressIsGiven() {
        keycloak = new LocalJwkServer("/realms/agencysuite/protocol/openid-connect/certs");
        String issuer = keycloak.baseUrl() + "/realms/agencysuite";

        for (String none : new String[] {null, "", "  "}) {
            JwtDecoder decoder = KeycloakJwtDecoders.forRealm(issuer, none, AUDIENCE);
            assertThat(decoder.decode(keycloak.token(issuer, AUDIENCE, SUB, claims -> { })).getSubject())
                    .isEqualTo(SUB);
        }
        assertThat(keycloak.requests()).isEqualTo(3);
    }

    @Test
    void choosesTheAddressOfTheKeys() {
        assertThat(KeycloakJwtDecoders.jwkSetUri(PUBLIC_ISSUER, null))
                .isEqualTo(PUBLIC_ISSUER + "/protocol/openid-connect/certs");
        assertThat(KeycloakJwtDecoders.jwkSetUri(PUBLIC_ISSUER, " "))
                .isEqualTo(PUBLIC_ISSUER + "/protocol/openid-connect/certs");
        assertThat(KeycloakJwtDecoders.jwkSetUri(PUBLIC_ISSUER,
                " http://keycloak:8080/realms/agencysuite/protocol/openid-connect/certs "))
                .isEqualTo("http://keycloak:8080/realms/agencysuite/protocol/openid-connect/certs");
    }
}
