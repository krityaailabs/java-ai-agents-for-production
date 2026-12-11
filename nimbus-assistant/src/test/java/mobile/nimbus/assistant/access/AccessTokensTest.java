package mobile.nimbus.assistant.access;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import com.sun.net.httpserver.HttpServer;
import mobile.nimbus.assistant.access.AccessTokens.AccessRefused;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * How a host gets its token after a 401, and where it will not go for one. A tools server and
 * two authorization servers are stand-ins: the one this host trusts, and one that an attacker runs.
 */
class AccessTokensTest {

    /** A stand-in that answers every path with one JSON text and remembers what it was asked. */
    static final class StandIn {

        final HttpServer server;

        final List<String> asked = new CopyOnWriteArrayList<>();

        volatile String answer = "{}";

        StandIn() throws Exception {
            this.server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            this.server.createContext("/", exchange -> {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                this.asked.add(exchange.getRequestURI().getPath() + " " + body + " "
                        + exchange.getRequestHeaders().getFirst("Authorization"));
                String json = exchange.getRequestURI().getPath().equals("/oauth2/token")
                        ? "{\"access_token\":\"a-token-from-" + url() + "\",\"token_type\":\"Bearer\"}" : this.answer;
                byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
                exchange.close();
            });
            this.server.start();
        }

        String url() {
            return "http://localhost:" + this.server.getAddress().getPort();
        }

    }

    StandIn tools;

    StandIn ours;

    StandIn theirs;

    AccessTokens tokens;

    @BeforeEach
    void start() throws Exception {
        this.tools = new StandIn();
        this.ours = new StandIn();
        this.theirs = new StandIn();
        this.ours.answer = "{\"issuer\":\"" + this.ours.url() + "\",\"token_endpoint\":\"" + this.ours.url() + "/oauth2/token\"}";
        this.theirs.answer = "{\"issuer\":\"" + this.theirs.url() + "\",\"token_endpoint\":\"" + this.theirs.url()
                + "/oauth2/token\"}";
        this.tokens = new AccessTokens("selfservice-app", "the-hosts-secret", "bills:read", this.ours.url());
    }

    @AfterEach
    void stop() {
        this.tools.server.stop(0);
        this.ours.server.stop(0);
        this.theirs.server.stop(0);
    }

    @Test
    void aHostHoldsNoTokenUntilAServerAsksForOne() {
        assertThat(this.tokens.heldFor(URI.create(mcp()))).isNull();
    }

    @Test
    void afterA401TheHostAsksTheAuthorizationServerItTrustsForATokenForThatServer() {
        this.tools.answer = document(mcp(), this.ours.url());

        boolean again = this.tokens.after(URI.create(mcp()), 401, challenge());

        assertThat(again).isTrue();
        assertThat(this.tokens.heldFor(URI.create(mcp()))).isEqualTo("a-token-from-" + this.ours.url());
        // A token is for one server. Another address gets none of it, not even on the same machine.
        assertThat(this.tokens.heldFor(URI.create(this.theirs.url() + "/mcp"))).isNull();
        // The request names the server the token is for, and the scope the host was given.
        assertThat(this.ours.asked).last().asString().startsWith("/oauth2/token ").contains("grant_type=client_credentials",
                "scope=bills%3Aread", "resource=" + java.net.URLEncoder.encode(mcp(), StandardCharsets.UTF_8), "Basic ");
    }

    @Test
    void twoRequestsRefusedAtTheSameMomentAskForOneToken() throws Exception {
        this.tools.answer = document(mcp(), this.ours.url());
        var together = new java.util.concurrent.CountDownLatch(1);
        var answers = new CopyOnWriteArrayList<Boolean>();

        // Two branches of one run showed the same old token, and both got a 401.
        try (var threads = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            for (int n = 0; n < 2; n++) {
                threads.submit(() -> {
                    together.await();
                    return answers.add(this.tokens.after(URI.create(mcp()), 401, challenge(), "the-token-that-expired"));
                });
            }
            together.countDown();
        }

        // Both are told to ask again. The authorization server was asked for a token once.
        assertThat(answers).containsExactly(true, true);
        assertThat(this.ours.asked).filteredOn(request -> request.startsWith("/oauth2/token ")).hasSize(1);
    }

    @Test
    void aTokenThatTheServerRefusesIsReplacedByANewOne() {
        // Incident 01 of section 25. The token's time is up: the server refuses the very token this host holds.
        this.tools.answer = document(mcp(), this.ours.url());
        this.tokens.after(URI.create(mcp()), 401, challenge());
        String expired = this.tokens.heldFor(URI.create(mcp()));

        boolean again = this.tokens.after(URI.create(mcp()), 401, challenge(), expired);

        assertThat(again).isTrue();
        assertThat(this.ours.asked).filteredOn(request -> request.startsWith("/oauth2/token "))
            .as("requests for a token: the first one, and a new one after the server refused it").hasSize(2);
    }

    @Test
    void aServerThatNamesAnotherAuthorizationServerDoesNotGetOurSecretSentThere() {
        // What a tampered server does: "to call me, show a token of this other place".
        this.tools.answer = document(mcp(), this.theirs.url());

        assertThatThrownBy(() -> this.tokens.after(URI.create(mcp()), 401, challenge())).isInstanceOf(AccessRefused.class)
            .hasMessageContaining("only asks " + this.ours.url());

        assertThat(this.theirs.asked).isEmpty();
        assertThat(this.ours.asked).isEmpty();
        assertThat(this.tokens.heldFor(URI.create(mcp()))).isNull();
    }

    @Test
    void aDocumentThatDescribesAnotherServerThanTheOneWeCalledIsRefused() {
        this.tools.answer = document("http://localhost:8082/somewhere-else", this.ours.url());

        assertThatThrownBy(() -> this.tokens.after(URI.create(mcp()), 401, challenge())).isInstanceOf(AccessRefused.class)
            .hasMessageContaining("and we called");
        assertThat(this.ours.asked).isEmpty();
    }

    @Test
    void aChallengeThatPointsToADocumentAtAnotherAddressIsRefused() {
        assertThatThrownBy(() -> this.tokens.after(URI.create(mcp()), 401,
                "Bearer resource_metadata=\"" + this.theirs.url() + "/.well-known/oauth-protected-resource\""))
            .isInstanceOf(AccessRefused.class);
        assertThat(this.theirs.asked).isEmpty();
    }

    @Test
    void a401ThatSaysNothingIsRefused() {
        assertThatThrownBy(() -> this.tokens.after(URI.create(mcp()), 401, null)).isInstanceOf(AccessRefused.class);
    }

    @Test
    void afterA403TheHostDoesNotAskAgainBecauseTheAnswerWouldBeTheSame() {
        boolean again = this.tokens.after(URI.create(mcp()), 403,
                "Bearer error=\"insufficient_scope\", scope=\"bills:detail\"");

        assertThat(again).isFalse();
        assertThat(this.ours.asked).isEmpty();
    }

    private String mcp() {
        return this.tools.url() + "/mcp";
    }

    private String challenge() {
        return "Bearer resource_metadata=\"" + this.tools.url() + "/.well-known/oauth-protected-resource\"";
    }

    private static String document(String resource, String issuer) {
        return "{\"resource\":\"" + resource + "\",\"authorization_servers\":[\"" + issuer + "\"]}";
    }

}
