package mobile.nimbus.gateway;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;

import org.springframework.test.context.DynamicPropertyRegistry;

/**
 * Tokens for the tests, signed with a key that is made when the tests start. The gateway under
 * test is told the public half, so no authorization server has to run. Everything else about a
 * token is checked by the server as in production: the signature, the times, the audience.
 */
final class TestTokens {

    /** The audience that the gateway under test expects: its own address, from application.properties. */
    static final String THIS_SERVER = "http://localhost:8088/mcp";

    private static final KeyPair KEYS = newKeys();

    private TestTokens() {
    }

    /** Call from a @DynamicPropertySource method: the server then trusts the key of this class. */
    static void trustedBy(DynamicPropertyRegistry registry) {
        registry.add("spring.security.oauth2.resourceserver.jwt.public-key-location", () -> "file:" + publicKeyFile());
        // Spring Boot uses the key above only when no issuer is configured, so the tests do not check who issued a token.
        registry.add("spring.security.oauth2.resourceserver.jwt.issuer-uri", () -> "");
    }

    /** A token as the authorization server gives it to a host: for the gateway, with these scopes. */
    static String of(String host, String... scopes) {
        return token(host, THIS_SERVER, Instant.now().plusSeconds(300), scopes);
    }

    static String token(String host, String audience, Instant expires, String... scopes) {
        try {
            JWTClaimsSet.Builder claims = new JWTClaimsSet.Builder().issuer("http://localhost:9000")
                .subject(host)
                .audience(audience)
                .issueTime(Date.from(expires.minusSeconds(300)))
                .expirationTime(Date.from(expires));
            if (scopes.length > 0) {
                claims.claim("scope", List.of(scopes));
            }
            SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), claims.build());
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

    private static Path publicKeyFile() {
        try {
            Path file = Files.createTempFile("nimbus-test-key", ".pem");
            file.toFile().deleteOnExit();
            String body = Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(KEYS.getPublic().getEncoded());
            Files.writeString(file, "-----BEGIN PUBLIC KEY-----\n" + body + "\n-----END PUBLIC KEY-----\n");
            return file;
        }
        catch (Exception failed) {
            throw new IllegalStateException(failed);
        }
    }

}
