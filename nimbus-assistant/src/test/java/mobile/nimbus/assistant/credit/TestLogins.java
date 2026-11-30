package mobile.nimbus.assistant.credit;

import java.math.BigInteger;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.stream.Collectors;

import com.sun.net.httpserver.HttpServer;

import org.springframework.test.context.DynamicPropertyRegistry;

/**
 * Advisers' tokens for the tests. Signed with a key made when the tests start; the public half is
 * served as a key set from a small HTTP server of the JDK, so no authorization server has to run.
 * The signature, the times, the audience and the issuer are checked as in production. The token is
 * made with the JDK alone, so that the tests that use it compile on the branch before the login too,
 * and can be seen failing there.
 */
final class TestLogins {

    /** What the trail says about a name that a test passes to {@link Credits} directly. */
    static final String IDENTITY = "a login named by the test";

    /** The issuer that the assistant trusts, from application.properties. */
    static final String OUR_SERVER = "http://localhost:9000";

    /** The audience that the assistant expects: its own address, from application.properties. */
    static final String THIS_SERVICE = "http://localhost:8080";

    private static final KeyPair KEYS = newKeys();

    private TestLogins() {
    }

    /**
     * Call from a @DynamicPropertySource method: the service then takes its keys from this class.
     * The issuer stays the one in application.properties; with a key set of its own, Spring Boot
     * still checks that every token comes from that issuer.
     */
    static void trustedBy(DynamicPropertyRegistry registry) {
        registry.add("spring.security.oauth2.resourceserver.jwt.jwk-set-uri", TestLogins::keySet);
    }

    /** A signed token, as the authorization server would issue it. */
    static String token(String subject, String audience, Instant expires, String... scopes) {
        return token(OUR_SERVER, subject, audience, expires, scopes);
    }

    /** A signed token with the key the service trusts, that says it comes from the given issuer. */
    static String token(String issuer, String subject, String audience, Instant expires, String... scopes) {
        String claims = "{\"iss\":\"" + issuer + "\",\"sub\":\"" + subject + "\",\"aud\":\"" + audience
                + "\",\"iat\":" + expires.minusSeconds(300).getEpochSecond() + ",\"exp\":" + expires.getEpochSecond()
                + (scopes.length == 0 ? "" : ",\"scope\":[" + Arrays.stream(scopes).map(one -> "\"" + one + "\"").collect(Collectors.joining(",")) + "]")
                + "}";
        String signed = part("{\"alg\":\"RS256\"}") + "." + part(claims);
        try {
            Signature rsa = Signature.getInstance("SHA256withRSA");
            rsa.initSign(KEYS.getPrivate());
            rsa.update(signed.getBytes(StandardCharsets.US_ASCII));
            return signed + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(rsa.sign());
        }
        catch (Exception failed) {
            throw new IllegalStateException(failed);
        }
    }

    private static String part(String json) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(json.getBytes(StandardCharsets.UTF_8));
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

    private static String keySetAddress;

    /** The public key as a JSON Web Key Set, served on a free port of this machine while the tests run. */
    private static synchronized String keySet() {
        if (keySetAddress == null) {
            RSAPublicKey key = (RSAPublicKey) KEYS.getPublic();
            byte[] body = ("{\"keys\":[{\"kty\":\"RSA\",\"alg\":\"RS256\",\"use\":\"sig\",\"n\":\"" + unsigned(key.getModulus())
                    + "\",\"e\":\"" + unsigned(key.getPublicExponent()) + "\"}]}").getBytes(StandardCharsets.UTF_8);
            try {
                HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
                server.createContext("/jwks", exchange -> {
                    exchange.getResponseHeaders().add("Content-Type", "application/json");
                    exchange.sendResponseHeaders(200, body.length);
                    exchange.getResponseBody().write(body);
                    exchange.close();
                });
                server.setExecutor(null);
                server.start();
                keySetAddress = "http://127.0.0.1:" + server.getAddress().getPort() + "/jwks";
            }
            catch (Exception failed) {
                throw new IllegalStateException(failed);
            }
        }
        return keySetAddress;
    }

    /** A number in Base64 without padding and without the sign byte, as a JSON Web Key writes it. */
    private static String unsigned(BigInteger number) {
        byte[] bytes = number.toByteArray();
        if (bytes.length > 1 && bytes[0] == 0) {
            bytes = Arrays.copyOfRange(bytes, 1, bytes.length);
        }
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

}
