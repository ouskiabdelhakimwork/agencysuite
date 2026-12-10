package ma.agencysuite.files;

import java.util.List;
import java.util.UUID;
import ma.agencysuite.LocalJwkServer;
import ma.agencysuite.TestTokens;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;

/**
 * Pour les tests qui passent par un <b>vrai serveur HTTP</b> (Tomcat sur un port libre) au lieu de MockMvc : depot ou
 * telechargement d'un vrai flux, coupure de connexion, fichiers temporaires. Les cles publiques du realm simule
 * ({@link LocalJwkServer}) sont servies sur 127.0.0.1 et declarees a l'application, qui verifie donc la signature de
 * vrais jetons (voir {@link #bearer}). Cle RSA generee a chaque execution, jamais ecrite sur disque.
 */
@TestConfiguration(proxyBeanMethods = false)
public class RealHttpTestConfiguration {

    private static final LocalJwkServer KEYCLOAK = new LocalJwkServer("/realms/agencysuite/protocol/openid-connect/certs");

    @Bean
    DynamicPropertyRegistrar realHttpProperties() {
        return registry -> registry.add("agencysuite.security.agency-jwk-set-uri", KEYCLOAK::jwkSetUri);
    }

    /** En-tete {@code Authorization} d'un vrai jeton signe du gerant de cette agence. */
    public static String bearer(UUID agencyId) {
        String token = KEYCLOAK.token(TestTokens.AGENCY_ISSUER, TestTokens.AUDIENCE, TestTokens.managerSub(agencyId),
                claims -> claims.claim("organization", List.of(agencyId.toString())));
        return "Bearer " + token;
    }
}
