package ma.agencysuite.iam.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.UUID;
import ma.agencysuite.LocalJwkServer;
import ma.agencysuite.TestTokens;
import ma.agencysuite.TestcontainersConfiguration;
import ma.agencysuite.iam.AuditTestData;
import ma.agencysuite.iam.AuditTestData.Row;
import ma.agencysuite.platform.PlatformTestData;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Derriere le proxy : adresse IP reelle du client lue dans X-Forwarded-For par la valve RemoteIpValve
 * ({@code server.forward-headers-strategy: native}), parce que l'appelant direct (127.0.0.1) est un
 * proxy interne. Vrai serveur sur un port libre : MockMvc ne passe pas par la valve de Tomcat.
 *
 * <p>Jetons reellement signes ; les cles du realm des agences sont lues a une adresse « interne »
 * ({@code agency-jwk-set-uri}), l'issuer public de {@link TestTokens} reste exige. L'adresse IP n'est
 * jamais exposee par l'API : elle est lue dans l'entree d'audit USER_LOGGED_IN.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
class ForwardedHeadersTest {

    private static final LocalJwkServer KEYCLOAK = new LocalJwkServer("/internal/realms/agencysuite/certs");

    /** Adresse de documentation (RFC 5737), jamais une vraie adresse. */
    private static final String CLIENT = "203.0.113.7";

    @DynamicPropertySource
    static void keysReadAtAnInternalAddress(DynamicPropertyRegistry registry) {
        registry.add("agencysuite.security.agency-jwk-set-uri", KEYCLOAK::jwkSetUri);
    }

    @AfterAll
    static void stopKeycloak() {
        KEYCLOAK.close();
    }

    @LocalServerPort
    private int port;
    @Autowired
    private PlatformTestData data;
    @Autowired
    private AuditTestData audit;

    private final String suffix = PlatformTestData.randomSuffix();

    @AfterEach
    void deleteTestAgencies() {
        data.deleteAgenciesWithSuffix(suffix);
    }

    @Test
    void theAuditKeepsTheClientAddressForwardedByAnInternalProxy() throws Exception {
        UUID agencyId = data.createAgency("fwd-a-" + suffix);

        assertThat(loginEvent(agencyId, CLIENT).statusCode()).isEqualTo(204);

        assertThat(audit.entries(agencyId)).extracting(Row::action, Row::ip)
                .containsExactly(tuple("USER_LOGGED_IN", CLIENT));
        assertThat(KEYCLOAK.requests()).isPositive();
    }

    @Test
    void aValueAddedBeforeTheProxyCannotReplaceTheAddressSeenByTheProxy() throws Exception {
        UUID agencyId = data.createAgency("fwd-b-" + suffix);

        // Le client envoie lui-meme une adresse, le proxy ajoute celle qu'il voit : seule la derniere
        // adresse non interne compte (pas de proxy de confiance configure).
        assertThat(loginEvent(agencyId, "198.51.100.23, " + CLIENT).statusCode()).isEqualTo(204);

        assertThat(audit.entries(agencyId)).extracting(Row::ip).containsExactly(CLIENT);
    }

    @Test
    void withoutForwardedHeaderTheDirectCallerIsKept() throws Exception {
        UUID agencyId = data.createAgency("fwd-c-" + suffix);

        assertThat(loginEvent(agencyId, null).statusCode()).isEqualTo(204);

        assertThat(audit.entries(agencyId)).extracting(Row::ip).containsExactly("127.0.0.1");
    }

    @Test
    void aTokenOfAnotherIssuerIsStillRefused() throws Exception {
        UUID agencyId = data.createAgency("fwd-d-" + suffix);
        String internalIssuer = KEYCLOAK.baseUrl() + "/realms/agencysuite";

        HttpResponse<String> response = post(KEYCLOAK.token(internalIssuer, TestTokens.AUDIENCE,
                TestTokens.managerSub(agencyId), claims -> claims.claim("organization", List.of(agencyId.toString()))),
                CLIENT);

        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(audit.entries(agencyId)).isEmpty();
    }

    /** POST /api/v1/me/login-events du gerant de l'agence, depuis 127.0.0.1. */
    private HttpResponse<String> loginEvent(UUID agencyId, String forwardedFor) throws Exception {
        String token = KEYCLOAK.token(TestTokens.AGENCY_ISSUER, TestTokens.AUDIENCE, TestTokens.managerSub(agencyId),
                claims -> claims.claim("organization", List.of(agencyId.toString())));
        return post(token, forwardedFor);
    }

    private HttpResponse<String> post(String token, String forwardedFor) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(
                        URI.create("http://127.0.0.1:" + port + "/api/v1/me/login-events"))
                .header("Authorization", "Bearer " + token)
                .POST(HttpRequest.BodyPublishers.noBody());
        if (forwardedFor != null) {
            request.header("X-Forwarded-For", forwardedFor);
        }
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }
}
