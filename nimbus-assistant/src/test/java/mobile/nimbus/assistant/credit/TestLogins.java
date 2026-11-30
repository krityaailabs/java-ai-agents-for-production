package mobile.nimbus.assistant.credit;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.stream.Collectors;

import org.springframework.test.context.DynamicPropertyRegistry;

/**
 * Advisers' tokens for the tests. Signed with a key made when the tests start; the service under
 * test is told the public half, so no authorization server has to run. The signature, the times
 * and the audience are checked as in production, and a test changes a token after signing it;
 * the issuer is not checked (see trustedBy). The token is made with the JDK alone, so that
 * the tests that use it compile on the branch before the login too, and can be seen failing there.
 */
final class TestLogins {

    /** What the trail says about a name that a test passes to {@link Credits} directly. */
    static final String IDENTITY = "a login named by the test";

    /** The audience that the assistant expects: its own address, from application.properties. */
    static final String THIS_SERVICE = "http://localhost:8080";

    private static final KeyPair KEYS = newKeys();

    private TestLogins() {
    }

    /** Call from a @DynamicPropertySource method: the service then trusts the key of this class. */
    static void trustedBy(DynamicPropertyRegistry registry) {
        registry.add("spring.security.oauth2.resourceserver.jwt.public-key-location", () -> "file:" + publicKeyFile());
        // Spring Boot uses the key above only when no issuer is configured. So these tests check the
        // signature, the times and the audience; the issuer is checked by the running service only.
        registry.add("spring.security.oauth2.resourceserver.jwt.issuer-uri", () -> "");
    }

    /** A signed token, as the authorization server would issue it. */
    static String token(String subject, String audience, Instant expires, String... scopes) {
        String claims = "{\"iss\":\"http://localhost:9000\",\"sub\":\"" + subject + "\",\"aud\":\"" + audience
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
