package mobile.nimbus.tools;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verifyNoInteractions;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * Who may call the server, tried over HTTP as a caller would. Each test is one sentence of the
 * security review, and each refusal is checked for what it tells an honest client to do next.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class WhoMayCallTest {

    static final String META = "\"_meta\":{\"mobile.nimbus/customerId\":1042,"
            + "\"io.modelcontextprotocol/protocolVersion\":\"2026-07-28\","
            + "\"io.modelcontextprotocol/clientCapabilities\":{}}";

    @LocalServerPort
    int port;

    @MockitoBean
    Billing billing;

    private final HttpClient http = HttpClient.newHttpClient();

    @DynamicPropertySource
    static void theServerTrustsTheKeyOfTheTests(DynamicPropertyRegistry registry) {
        TestTokens.trustedBy(registry);
    }

    @Test
    void withoutATokenNothingIsAnsweredAndTheRefusalSaysWhereToLook() throws Exception {
        HttpResponse<String> list = post("tools/list", null, null, "{" + META + "}");

        assertThat(list.statusCode()).isEqualTo(401);
        assertThat(list.headers().firstValue("WWW-Authenticate").orElse(""))
            .startsWith("Bearer ")
            .contains("resource_metadata=\"http://localhost:" + this.port + "/.well-known/oauth-protected-resource\"");
        assertThat(list.headers().firstValue("Set-Cookie")).isEmpty();
        assertThat(list.body()).isEmpty();
    }

    @Test
    void theDocumentAboutThisServerNamesItsAuthorizationServerAndNeedsNoToken() throws Exception {
        HttpResponse<String> document = this.http.send(HttpRequest
            .newBuilder(URI.create("http://localhost:" + this.port + "/.well-known/oauth-protected-resource"))
            .build(), HttpResponse.BodyHandlers.ofString());

        assertThat(document.statusCode()).isEqualTo(200);
        assertThat(document.body()).doesNotContain("\"tls_client_certificate_bound_access_tokens\":true");
        assertThat(document.body()).contains("\"resource\":\"http://localhost:8085/mcp\"",
                "\"authorization_servers\":[\"http://localhost:9000\"]",
                "\"scopes_supported\":[\"bills:detail\",\"bills:read\",\"credits:apply\",\"credits:propose\",\"lines:read\"]");
    }

    @Test
    void aTokenWithTheToolsScopeIsAnswered() throws Exception {
        given(this.billing.lastBills(anyInt(), anyInt())).willReturn(List.of());

        HttpResponse<String> call = call("recentBills", "{\"count\":1}", TestTokens.of("selfservice-app", "bills:read"));

        assertThat(call.statusCode()).isEqualTo(200);
        assertThat(call.body()).contains("\"isError\":false");
    }

    @Test
    void aTokenThatWasIssuedForAnotherServerIsRefused() throws Exception {
        String forBilling = TestTokens.token("selfservice-app", "http://localhost:8082", Instant.now().plusSeconds(300),
                "bills:read");

        HttpResponse<String> call = call("recentBills", "{\"count\":1}", forBilling);

        assertThat(call.statusCode()).isEqualTo(401);
        assertThat(call.headers().firstValue("WWW-Authenticate").orElse("")).contains("error=\"invalid_token\"", "aud");
        verifyNoInteractions(this.billing);
    }

    @Test
    void aTokenThatHasExpiredIsRefused() throws Exception {
        String old = TestTokens.token("selfservice-app", TestTokens.THIS_SERVER, Instant.now().minusSeconds(120),
                "bills:read");

        HttpResponse<String> call = call("recentBills", "{\"count\":1}", old);

        assertThat(call.statusCode()).isEqualTo(401);
        assertThat(call.headers().firstValue("WWW-Authenticate").orElse("")).contains("error=\"invalid_token\"", "expired");
    }

    @Test
    void aTokenThatSomebodyElseSignedIsRefused() throws Exception {
        String[] parts = TestTokens.of("selfservice-app", "bills:read").split("\\.");
        String forged = parts[0] + "." + parts[1] + "." + parts[2].substring(0, parts[2].length() - 6) + "AAAAAA";

        assertThat(call("recentBills", "{\"count\":1}", forged).statusCode()).isEqualTo(401);
        verifyNoInteractions(this.billing);
    }

    @Test
    void aCallWithoutTheToolsScopeIsForbiddenAndToldWhichScopeIsMissing() throws Exception {
        HttpResponse<String> call = call("bill", "{\"billId\":90311}", TestTokens.of("selfservice-app", "bills:read"));

        assertThat(call.statusCode()).isEqualTo(403);
        assertThat(call.headers().firstValue("WWW-Authenticate").orElse("")).contains("error=\"insufficient_scope\"",
                "scope=\"bills:detail\"", "resource_metadata=");
        verifyNoInteractions(this.billing);
    }

    @Test
    void theNameInTheHeaderCannotBeUsedToGetPastTheScope() throws Exception {
        // The header names a tool that the token may call. The body names one that it may not.
        HttpResponse<String> call = post("tools/call", "recentBills", TestTokens.of("selfservice-app", "bills:read"),
                "{\"name\":\"bill\",\"arguments\":{\"billId\":90311}," + META + "}");

        assertThat(call.statusCode()).isEqualTo(400);
        assertThat(call.body()).contains("\"error\"", "Mcp-Name");
        verifyNoInteractions(this.billing);
    }

    @Test
    void aCallThatNamesNoToolInAHeaderIsForbiddenWhateverItsBodySays() throws Exception {
        HttpResponse<String> call = post("tools/call", null, TestTokens.of("selfservice-app", "bills:read"),
                "{\"name\":\"bill\",\"arguments\":{\"billId\":90311}," + META + "}");

        assertThat(call.statusCode()).isEqualTo(403);
        verifyNoInteractions(this.billing);
    }

    @Test
    void aCallThatNamesNoMethodInAHeaderIsNotRun() throws Exception {
        // The filter looks for calls by the header. A request without that header must not be a way round it.
        HttpResponse<String> call = this.http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + this.port + "/mcp"))
            .header("Content-Type", "application/json")
            .header("Accept", "application/json, text/event-stream")
            .header("Authorization", "Bearer " + TestTokens.of("selfservice-app", "bills:read"))
            .POST(HttpRequest.BodyPublishers.ofString("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":"
                    + "{\"name\":\"bill\",\"arguments\":{\"billId\":90311}," + META + "}}"))
            .build(), HttpResponse.BodyHandlers.ofString());

        assertThat(call.statusCode()).isEqualTo(400);
        assertThat(call.body()).contains("Missing required header: Mcp-Method");
        verifyNoInteractions(this.billing);
    }

    @Test
    void aHeaderSentTwiceOrInOtherLettersIsNoWayRoundTheScope() throws Exception {
        // The token may call recentBills. The body calls bill. Each row is another way of writing the two headers.
        String[][] lies = { { "tools/list", "tools/call", "bill", null }, { "tools/call", "tools/list", "bill", null },
                { "Tools/Call", null, "bill", null }, { "tools/call", null, "recentBills", "bill" },
                { "tools/call", null, "bill", "recentBills" }, { "tools/call", null, "RecentBills", null } };
        for (String[] lie : lies) {
            HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + this.port + "/mcp"))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json, text/event-stream")
                .header("MCP-Protocol-Version", "2026-07-28")
                .header("Authorization", "Bearer " + TestTokens.of("selfservice-app", "bills:read"))
                .header("Mcp-Method", lie[0])
                .header("Mcp-Name", lie[2])
                .POST(HttpRequest.BodyPublishers.ofString("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":"
                        + "{\"name\":\"bill\",\"arguments\":{\"billId\":90311}," + META + "}}"));
            if (lie[1] != null) {
                request.header("Mcp-Method", lie[1]);
            }
            if (lie[3] != null) {
                request.header("Mcp-Name", lie[3]);
            }

            int status = this.http.send(request.build(), HttpResponse.BodyHandlers.ofString()).statusCode();

            // Refused by our filter (403) or by the server behind it (400). Never run.
            assertThat(status).as(String.join(" ", java.util.Arrays.toString(lie))).isIn(400, 403);
        }
        verifyNoInteractions(this.billing);
    }

    @Test
    void aCallThatSaysInItsHeaderThatItIsAListIsNotRun() throws Exception {
        // The filter lets a list pass without a scope. So a call must not be able to travel as one.
        HttpResponse<String> call = post("tools/list", null, TestTokens.of("selfservice-app", "bills:read"),
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"bill\",\"arguments\":{\"billId\":90311},"
                        + META + "}}",
                true);

        assertThat(call.statusCode()).isEqualTo(400);
        assertThat(call.body()).contains("\"error\"");
        verifyNoInteractions(this.billing);
    }

    @Test
    void theListNeedsATokenAndNoScope() throws Exception {
        HttpResponse<String> list = post("tools/list", null, TestTokens.of("selfservice-app"), "{" + META + "}");

        assertThat(list.statusCode()).isEqualTo(200);
        assertThat(list.body()).contains("\"name\":\"recentBills\"", "\"name\":\"bill\"");
    }

    private HttpResponse<String> call(String tool, String arguments, String token) throws Exception {
        return post("tools/call", tool, token, "{\"name\":\"" + tool + "\",\"arguments\":" + arguments + "," + META + "}");
    }

    private HttpResponse<String> post(String method, String name, String token, String params) throws Exception {
        return post(method, name, token,
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"" + method + "\",\"params\":" + params + "}", true);
    }

    /** With wholeBody, the body is sent as it is given, so that it can say something else than the header. */
    private HttpResponse<String> post(String method, String name, String token, String body, boolean wholeBody)
            throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + this.port + "/mcp"))
            .header("Content-Type", "application/json")
            .header("Accept", "application/json, text/event-stream")
            .header("MCP-Protocol-Version", "2026-07-28")
            .header("Mcp-Method", method)
            .POST(HttpRequest.BodyPublishers.ofString(body));
        if (name != null) {
            request.header("Mcp-Name", name);
        }
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return this.http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

}
