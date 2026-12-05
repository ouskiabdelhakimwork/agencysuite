package ma.agencysuite;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * Cles publiques d'un realm simule, servies en HTTP sur 127.0.0.1 (port libre), et jetons signes
 * avec la cle privee correspondante. Remplace Keycloak pour verifier la vraie chaine de decodage
 * (signature, adresse des cles, issuer, audience) : les jetons de {@link TestTokens} evitent la
 * verification de signature et ne peuvent pas montrer d'ou les cles sont lues. Cle RSA generee a
 * chaque instance, jamais ecrite sur disque.
 */
public final class LocalJwkServer implements AutoCloseable {

    private final RSAKey key;
    private final HttpServer server;
    private final String path;
    private final AtomicInteger requests = new AtomicInteger();

    /** Serveur demarre, cles servies sur {@code path} (ex. {@code /internal/certs}). */
    public LocalJwkServer(String path) {
        this.path = path;
        try {
            this.key = new RSAKeyGenerator(2048).keyID("test-key").generate();
            this.server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        byte[] jwks = new JWKSet(key.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
        server.createContext(path, exchange -> {
            requests.incrementAndGet();
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, jwks.length);
            try (OutputStream body = exchange.getResponseBody()) {
                body.write(jwks);
            }
        });
        server.start();
    }

    /** Adresse de base, sans chemin (ex. {@code http://127.0.0.1:51234}). */
    public String baseUrl() {
        return "http://" + server.getAddress().getHostString() + ":" + server.getAddress().getPort();
    }

    /** Adresse complete des cles publiques. */
    public String jwkSetUri() {
        return baseUrl() + path;
    }

    /** Nombre de lectures des cles publiques. */
    public int requests() {
        return requests.get();
    }

    /**
     * Jeton d'acces signe RS256 (forme d'un jeton Keycloak) : issuer, audience et sub donnes, valable
     * cinq minutes ; {@code claims} ajoute ou remplace des claims.
     */
    public String token(String issuer, String audience, String subject, Consumer<JWTClaimsSet.Builder> claims) {
        Instant now = Instant.now();
        JWTClaimsSet.Builder builder = new JWTClaimsSet.Builder()
                .issuer(issuer)
                .audience(audience)
                .subject(subject)
                .issueTime(Date.from(now.minusSeconds(10)))
                .expirationTime(Date.from(now.plusSeconds(300)));
        claims.accept(builder);
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256)
                .keyID(key.getKeyID())
                .type(JOSEObjectType.JWT)
                .build(), builder.build());
        try {
            jwt.sign(new RSASSASigner(key));
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
        return jwt.serialize();
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
