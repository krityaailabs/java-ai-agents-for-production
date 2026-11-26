package mobile.nimbus.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;

/**
 * The authorization server as a host meets it: it is started, and asked for tokens over HTTP.
 * What a token says is read from its middle part, which is JSON in Base64.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class TokensTest {

    static final String TOOLS_SERVER = "http://localhost:8085/mcp";

    @LocalServerPort
    int port;

    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void aHostGetsATokenInItsOwnNameWithTheScopeItAskedFor() throws Exception {
        HttpResponse<String> answer = ask("selfservice-app", "selfservice-local", "scope=bills%3Aread");

        assertThat(answer.statusCode()).isEqualTo(200);
        assertThat(claims(answer)).contains("\"sub\":\"selfservice-app\"", "\"scope\":[\"bills:read\"]");
        assertThat(answer.body()).contains("\"expires_in\":");
    }

    @Test
    void aWrongSecretGetsNoToken() throws Exception {
        HttpResponse<String> answer = ask("selfservice-app", "not-the-secret", "scope=bills%3Aread");

        assertThat(answer.statusCode()).isEqualTo(401);
        assertThat(answer.body()).contains("invalid_client").doesNotContain("access_token");
    }

    @Test
    void aHostCannotAskForAScopeItWasNotGiven() throws Exception {
        HttpResponse<String> answer = ask("selfservice-app", "selfservice-local", "scope=bills%3Adetail");

        assertThat(answer.statusCode()).isEqualTo(400);
        assertThat(answer.body()).contains("invalid_scope");
    }

    @Test
    void aTokenSaysForWhichServerItIsWhenTheHostNamesOne() throws Exception {
        HttpResponse<String> answer = ask("selfservice-app", "selfservice-local",
                "scope=bills%3Aread&resource=" + URLEncoder.encode(TOOLS_SERVER, StandardCharsets.UTF_8));

        assertThat(claims(answer)).contains("\"aud\":\"" + TOOLS_SERVER + "\"");
    }

    @Test
    void aTokenForNoServerInParticularIsATokenThatNoServerOfOursAccepts() throws Exception {
        HttpResponse<String> answer = ask("selfservice-app", "selfservice-local", "scope=bills%3Aread");

        // The audience is the host's own name. No tools server has that name.
        assertThat(claims(answer)).contains("\"aud\":\"selfservice-app\"");
    }

    @Test
    void aHostCannotGetATokenForAServerThatIsNotOnItsList() throws Exception {
        HttpResponse<String> answer = ask("selfservice-app", "selfservice-local",
                "scope=bills%3Aread&resource=" + URLEncoder.encode("http://localhost:8082", StandardCharsets.UTF_8));

        assertThat(answer.statusCode()).isEqualTo(400);
        assertThat(answer.body()).contains("invalid_target").doesNotContain("access_token");
    }

    @Test
    void theGatewayIsAHostOfTheServersBehindItAndNotOfItself() throws Exception {
        assertThat(claims(ask("nimbus-gateway", "nimbus-local",
                "scope=bills%3Aread&resource=" + URLEncoder.encode(TOOLS_SERVER, StandardCharsets.UTF_8))))
            .contains("\"sub\":\"nimbus-gateway\"", "\"aud\":\"" + TOOLS_SERVER + "\"");
        assertThat(ask("nimbus-gateway", "nimbus-local",
                "resource=" + URLEncoder.encode("http://localhost:8088/mcp", StandardCharsets.UTF_8)).statusCode())
            .isEqualTo(400);
    }

    private HttpResponse<String> ask(String client, String secret, String form) throws Exception {
        String basic = Base64.getEncoder().encodeToString((client + ":" + secret).getBytes(StandardCharsets.UTF_8));
        return this.http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + this.port + "/oauth2/token"))
            .header("Content-Type", "application/x-www-form-urlencoded")
            .header("Authorization", "Basic " + basic)
            .POST(HttpRequest.BodyPublishers.ofString("grant_type=client_credentials&" + form))
            .build(), HttpResponse.BodyHandlers.ofString());
    }

    /** The middle part of the token in an answer, decoded: the claims, as JSON text. */
    private static String claims(HttpResponse<String> answer) {
        String token = answer.body().replaceFirst(".*\"access_token\":\"([^\"]*)\".*", "$1");
        return new String(Base64.getUrlDecoder().decode(token.split("\\.")[1]), StandardCharsets.UTF_8);
    }

}
