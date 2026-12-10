package mobile.nimbus.billing;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.Date;
import java.util.List;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import org.springframework.test.context.DynamicPropertyRegistry;

/**
 * Tokens for the tests of billing, signed with a key that exists only while the tests run. A small
 * server publishes that key as the authorization server publishes its own, and billing is told to
 * read its keys there. Everything else is billing's own configuration: the issuer, the audience and
 * the rule for credits are checked exactly as in production.
 */
final class TestTokens {

    static final String ISSUER = "http://localhost:9000";

    static final String BILLING = "http://localhost:8082";

    private static final KeyPair KEYS = newKeys();

    private static final HttpServer KEY_SET = keySet();

    private TestTokens() {
    }

    /** Call from a @DynamicPropertySource method: billing then reads its keys from the server of the tests. */
    static void trustedBy(DynamicPropertyRegistry registry) {
        registry.add("spring.security.oauth2.resourceserver.jwt.jwk-set-uri",
                () -> "http://localhost:" + KEY_SET.getAddress().getPort() + "/oauth2/jwks");
    }

    /** A token as the authorization server gives it to a client: for billing, with these scopes. */
    static String of(String client, String... scopes) {
        return token(client, BILLING, scopes);
    }

    static String token(String client, String audience, String... scopes) {
        return fromIssuer(ISSUER, client, audience, scopes);
    }

    static String fromIssuer(String issuer, String client, String audience, String... scopes) {
        try {
            Instant now = Instant.now();
            JWTClaimsSet.Builder claims = new JWTClaimsSet.Builder().issuer(issuer)
                .subject(client)
                .audience(audience)
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plusSeconds(300)));
            if (scopes.length > 0) {
                claims.claim("scope", List.of(scopes));
            }
            SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("tests").build(), claims.build());
            jwt.sign(new RSASSASigner((RSAPrivateKey) KEYS.getPrivate()));
            return jwt.serialize();
        }
        catch (Exception failed) {
            throw new IllegalStateException(failed);
        }
    }

    private static KeyPair newKeys() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        }
        catch (Exception failed) {
            throw new IllegalStateException(failed);
        }
    }

    private static HttpServer keySet() {
        try {
            String keys = "{\"keys\":[" + new RSAKey.Builder((RSAPublicKey) KEYS.getPublic()).keyID("tests").build().toJSONString() + "]}";
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.createContext("/oauth2/jwks", exchange -> {
                byte[] body = keys.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
                exchange.close();
            });
            server.start();
            return server;
        }
        catch (Exception failed) {
            throw new IllegalStateException(failed);
        }
    }

}
