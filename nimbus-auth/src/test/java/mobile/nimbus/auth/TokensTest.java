package mobile.nimbus.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.CookieManager;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.security.oauth2.server.authorization.autoconfigure.servlet.OAuth2AuthorizationServerProperties;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;

/**
 * The authorization server as a host meets it: it is started, and asked for tokens over HTTP.
 * What a token says is read from its middle part, which is JSON in Base64.
 */
// The tests log in with the laptop passwords, whatever the environment variables say for the running server.
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
        "nimbus.auth.local-advisers[0].login=asha.k", "nimbus.auth.local-advisers[0].password=asha-local",
        "nimbus.auth.local-advisers[1].login=ravi.m", "nimbus.auth.local-advisers[1].password=ravi-local" })
class TokensTest {

    static final String TOOLS_SERVER = "http://localhost:8085/mcp";

    @LocalServerPort
    int port;

    @Autowired
    OAuth2AuthorizationServerProperties server;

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

    @Test
    void noHostThatAsksInItsOwnNameCanGetTheScopeForDecidingOnACredit() throws Exception {
        // Every client in the properties that may ask in its own name, also one that is added later.
        var hosts = this.server.getClient().values().stream()
            .map(OAuth2AuthorizationServerProperties.Client::getRegistration)
            .filter(client -> client.getAuthorizationGrantTypes().contains("client_credentials"))
            .toList();
        assertThat(hosts).hasSizeGreaterThanOrEqualTo(4);
        for (var host : hosts) {
            HttpResponse<String> answer = ask(host.getClientId(), host.getClientSecret().replace("{noop}", ""), "scope=credits%3Adecide");

            assertThat(answer.statusCode()).as(host.getClientId()).isEqualTo(400);
            assertThat(answer.body()).as(host.getClientId()).contains("invalid_scope").doesNotContain("access_token");
        }
    }

    @Test
    void theAdvisersScreenCannotGetATokenInItsOwnName() throws Exception {
        HttpResponse<String> answer = ask("advisers-screen", "advisers-local", "scope=credits%3Adecide");

        assertThat(answer.statusCode()).isEqualTo(400);
        assertThat(answer.body()).contains("unauthorized_client").doesNotContain("access_token");
    }

    @Test
    void anAdviserWhoLogsInAndTypesTheCodeGivesTheScreenATokenInTheAdvisersName() throws Exception {
        String codes = screen("/oauth2/device_authorization", "scope=credits%3Adecide").body();
        String deviceCode = field(codes, "device_code");
        String userCode = field(codes, "user_code");
        assertThat(field(codes, "verification_uri")).isEqualTo("http://localhost:" + this.port + "/activate");
        assertThat(field(codes, "verification_uri_complete"))
            .isEqualTo("http://localhost:" + this.port + "/activate?user_code=" + userCode);

        // Before anybody typed the code in, the screen is told to wait.
        assertThat(token(deviceCode).body()).contains("authorization_pending").doesNotContain("access_token");

        Browser browser = new Browser();
        assertThat(browser.logIn("asha.k", "asha-local")).isTrue();
        // The address the screen printed is a page with a field for the code, and its form sends the code on.
        assertThat(browser.get("/activate").body()).contains("action=\"/oauth2/device_verification\"", "name=\"user_code\"");
        HttpResponse<String> typed = browser.get("/oauth2/device_verification?user_code=" + userCode);
        // The page shows the code again, and asks.
        assertThat(typed.statusCode()).isEqualTo(200);
        assertThat(typed.body()).contains("Consent required", userCode, "credits:decide");
        assertThat(token(deviceCode).body()).contains("authorization_pending");

        HttpResponse<String> agreed = browser.agree(typed.body());
        assertThat(agreed.statusCode()).isEqualTo(302);
        assertThat(agreed.headers().firstValue("Location").orElse("")).endsWith("/?success");

        HttpResponse<String> answer = token(deviceCode);
        assertThat(answer.statusCode()).isEqualTo(200);
        assertThat(claims(answer)).contains("\"sub\":\"asha.k\"", "\"scope\":[\"credits:decide\"]",
                "\"aud\":\"http://localhost:8080\"");
        // A code is good for one token.
        assertThat(token(deviceCode).statusCode()).isEqualTo(400);
    }

    @Test
    void theAddressWithTheCodeInItLeadsToThePageThatAsksAfterTheLogin() throws Exception {
        String codes = screen("/oauth2/device_authorization", "scope=credits%3Adecide").body();
        String userCode = field(codes, "user_code");
        Browser browser = new Browser();

        // Not logged in yet: first the login page.
        assertThat(browser.get("/activate?user_code=" + userCode).headers().firstValue("Location").orElse("")).endsWith("/login");
        browser.logIn("asha.k", "asha-local");
        HttpResponse<String> opened = browser.get("/activate?user_code=" + userCode);

        assertThat(opened.statusCode()).isEqualTo(302);
        assertThat(opened.headers().firstValue("Location").orElse("")).endsWith("/oauth2/device_verification?user_code=" + userCode);
        assertThat(browser.get("/oauth2/device_verification?user_code=" + userCode).body()).contains("Consent required", userCode);
    }

    @Test
    void thePageShowsTheCodeAndAsksAtEveryLoginNotOnlyTheFirst() throws Exception {
        for (int login = 1; login <= 2; login++) {
            String codes = screen("/oauth2/device_authorization", "scope=credits%3Adecide").body();
            Browser browser = new Browser();
            browser.logIn("asha.k", "asha-local");
            HttpResponse<String> typed = browser.get("/oauth2/device_verification?user_code=" + field(codes, "user_code"));

            assertThat(typed.statusCode()).as("login %d", login).isEqualTo(200);
            assertThat(typed.body()).as("login %d", login).contains("Consent required", field(codes, "user_code"));
            browser.agree(typed.body());
            assertThat(token(field(codes, "device_code")).statusCode()).as("login %d", login).isEqualTo(200);
        }
    }

    @Test
    void aWrongPasswordLogsNobodyInAndTheScreenGetsNoToken() throws Exception {
        String codes = screen("/oauth2/device_authorization", "scope=credits%3Adecide").body();

        Browser browser = new Browser();
        assertThat(browser.logIn("asha.k", "not-her-password")).isFalse();
        HttpResponse<String> typed = browser.get("/oauth2/device_verification?user_code=" + field(codes, "user_code"));

        assertThat(typed.headers().firstValue("Location").orElse("")).endsWith("/login");
        assertThat(token(field(codes, "device_code")).body()).contains("authorization_pending").doesNotContain("access_token");
    }

    @Test
    void anAdviserWhoDoesNotConfirmTheCodeGivesTheScreenNoToken() throws Exception {
        String codes = screen("/oauth2/device_authorization", "scope=credits%3Adecide").body();
        Browser browser = new Browser();
        browser.logIn("asha.k", "asha-local");
        String page = browser.get("/oauth2/device_verification?user_code=" + field(codes, "user_code")).body();

        // "Cancel" sends the form with no scope ticked.
        browser.agree(page, false);

        assertThat(token(field(codes, "device_code")).body()).contains("access_denied").doesNotContain("access_token");
    }

    @Test
    void aTokenForTheAdviserIsForTheAssistantAndNothingElse() throws Exception {
        String codes = screen("/oauth2/device_authorization", "scope=credits%3Adecide").body();
        Browser browser = new Browser();
        browser.logIn("ravi.m", "ravi-local");
        browser.agree(browser.get("/oauth2/device_verification?user_code=" + field(codes, "user_code")).body());

        HttpResponse<String> answer = screen("/oauth2/token", "grant_type=urn%3Aietf%3Aparams%3Aoauth%3Agrant-type%3Adevice_code"
                + "&device_code=" + field(codes, "device_code") + "&resource=" + URLEncoder.encode(TOOLS_SERVER, StandardCharsets.UTF_8));

        assertThat(answer.statusCode()).isEqualTo(400);
        assertThat(answer.body()).contains("invalid_target").doesNotContain("access_token");
    }

    private HttpResponse<String> token(String deviceCode) throws Exception {
        return screen("/oauth2/token", "grant_type=urn%3Aietf%3Aparams%3Aoauth%3Agrant-type%3Adevice_code&device_code="
                + deviceCode + "&resource=" + URLEncoder.encode("http://localhost:8080", StandardCharsets.UTF_8));
    }

    private HttpResponse<String> screen(String path, String form) throws Exception {
        String basic = Base64.getEncoder().encodeToString("advisers-screen:advisers-local".getBytes(StandardCharsets.UTF_8));
        return this.http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + this.port + path))
            .header("Content-Type", "application/x-www-form-urlencoded")
            .header("Authorization", "Basic " + basic)
            .POST(HttpRequest.BodyPublishers.ofString(form))
            .build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String field(String json, String name) {
        return json.replaceFirst(".*\"" + name + "\":\"([^\"]*)\".*", "$1");
    }

    /** What an adviser's browser does: keeps the session cookie, and sends the login form with its token against forgery. */
    private final class Browser {

        private final HttpClient client = HttpClient.newBuilder().cookieHandler(new CookieManager())
            .followRedirects(HttpClient.Redirect.NEVER).build();

        boolean logIn(String login, String password) throws Exception {
            String page = get("/login").body();
            String csrf = page.replaceFirst("(?s).*name=\"_csrf\" type=\"hidden\" value=\"([^\"]*)\".*", "$1");
            HttpResponse<String> sent = this.client.send(request("/login")
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString("username=" + URLEncoder.encode(login, StandardCharsets.UTF_8)
                        + "&password=" + URLEncoder.encode(password, StandardCharsets.UTF_8) + "&_csrf=" + csrf))
                .build(), HttpResponse.BodyHandlers.ofString());
            return !sent.headers().firstValue("Location").orElse("").contains("error");
        }

        /** Ticks the scope on the page that asks, and sends it. */
        HttpResponse<String> agree(String page) throws Exception {
            return agree(page, true);
        }

        HttpResponse<String> agree(String page, boolean ticked) throws Exception {
            String form = "client_id=advisers-screen&state=" + URLEncoder.encode(hidden(page, "state"), StandardCharsets.UTF_8)
                    + "&user_code=" + hidden(page, "user_code") + (ticked ? "&scope=credits%3Adecide" : "");
            return this.client.send(request("/oauth2/device_verification")
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form))
                .build(), HttpResponse.BodyHandlers.ofString());
        }

        private static String hidden(String page, String name) {
            return page.replaceFirst("(?s).*name=\"" + name + "\" value=\"([^\"]*)\".*", "$1");
        }

        HttpResponse<String> get(String path) throws Exception {
            return this.client.send(request(path).header("Accept", "text/html").GET().build(), HttpResponse.BodyHandlers.ofString());
        }

        private HttpRequest.Builder request(String path) {
            return HttpRequest.newBuilder(URI.create("http://localhost:" + TokensTest.this.port + path));
        }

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
