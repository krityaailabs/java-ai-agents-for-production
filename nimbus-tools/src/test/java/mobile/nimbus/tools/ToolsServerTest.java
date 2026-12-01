package mobile.nimbus.tools;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.BDDMockito.given;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;

import mobile.nimbus.tools.Billing.Bill;
import mobile.nimbus.tools.Billing.Line;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.client.ResourceAccessException;

/**
 * The server as a client meets it: over HTTP, in the 2026-07-28 revision of the protocol.
 * Billing is replaced by a mock, so these tests need nothing else to be running.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class ToolsServerTest {

    static final String PROTOCOL = "\"io.modelcontextprotocol/protocolVersion\":\"2026-07-28\","
            + "\"io.modelcontextprotocol/clientCapabilities\":{}";

    /** The _meta of a request that says nothing about a customer. */
    static final String META = "\"_meta\":{" + PROTOCOL + "}";

    /** The _meta of a request for customer 1042, as a host writes it. */
    static final String FOR_1042 = "\"_meta\":{\"mobile.nimbus/customerId\":1042," + PROTOCOL + "}";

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
    void everyToolSaysThatItOnlyReadsExceptTheOneThatWritesACredit() throws Exception {
        String list = post("tools/list", null, "{" + META + "}").body();

        assertThat(list).contains("\"name\":\"recentBills\"", "\"name\":\"bill\"", "\"name\":\"amountDue\"");
        // As many hints as there are input schemas, however many tools there are. Exactly one says that it does not only read.
        int tools = list.split("\"inputSchema\"", -1).length - 1;
        // From section 17 two say so: the credit, and taking one back.
        assertThat(list.split("\"readOnlyHint\":true", -1)).hasSize(tools - 1);
        assertThat(list.split("\"readOnlyHint\":false", -1)).hasSize(3);
        assertThat(list).containsPattern("\"name\":\"reverseCredit\".*\"readOnlyHint\":false");
        assertThat(list).containsPattern("\"name\":\"applyCredit\".*\"readOnlyHint\":false");
        assertThat(list).doesNotContain("\"destructiveHint\":true");
    }

    @Test
    void noToolHasAnArgumentThatSaysWhoseBillsAreMeant() throws Exception {
        String list = post("tools/list", null, "{" + META + "}").body();

        assertThat(list).doesNotContain("customerId");
    }

    @Test
    void aCallReturnsTheBillsAsTextAndAsData() throws Exception {
        given(this.billing.lastBills(1042, 1)).willReturn(List.of(new Bill(90311, "2026-10", new BigDecimal("1249.62"),
                "2026-11-05", "UNPAID", List.of(new Line("RC", "Monthly plan PP-499", new BigDecimal("499.00"))))));

        String answer = call("{\"count\":1}", FOR_1042).body();

        assertThat(answer).contains("\"isError\":false", "\\\"billId\\\":90311", "\\\"amountDue\\\":1249.62");
        assertThat(answer).contains("\"structuredContent\":[{\"billId\":90311", "\"amountDue\":1249.62");
    }

    @Test
    void aRequestThatDoesNotSayWhichCustomerIsRefusedBeforeBillingIsAsked() throws Exception {
        String answer = call("{\"count\":1}", META).body();

        assertThat(answer).contains("\"isError\":true", "This request does not say which customer it is for.");
    }

    @Test
    void aRefusalIsOneSentenceAndIsSentOnce() throws Exception {
        HttpResponse<String> answer = call("{\"count\":9}", FOR_1042);

        // Not a protocol error: the request was well formed, and the tool said no.
        assertThat(answer.statusCode()).isEqualTo(200);
        assertThat(answer.body()).contains("\"isError\":true");
        // See the comment in Refusal: the framework adds the message of the root cause.
        assertThat(answer.body().split("count must be between 1 and 3, but was 9", -1)).hasSize(2);
    }

    @Test
    void whenBillingIsDownTheCallerGetsASentenceAndNoHostName() throws Exception {
        given(this.billing.lastBills(anyInt(), anyInt()))
            .willThrow(new ResourceAccessException("I/O error on GET request for \"http://billing.internal:8082/customers/1042/bills\""));

        String answer = call("{\"count\":1}", FOR_1042).body();

        assertThat(answer).contains("\"isError\":true", BillTools.UNAVAILABLE);
        assertThat(answer).doesNotContain("billing.internal", "8082", "I/O");
    }

    @Test
    void aBugOfOursIsNotTheCallersToRead() throws Exception {
        given(this.billing.lastBills(anyInt(), anyInt())).willThrow(new NullPointerException("bills is null in Billing.toBill"));

        String answer = call("{\"count\":1}", FOR_1042).body();

        assertThat(answer).contains("\"isError\":true", BillTools.UNAVAILABLE).doesNotContain("toBill", "null");
    }

    @Test
    void aToolThatHasNoScopeCanBeCalledByNobodyAndThatIncludesAToolThatDoesNotExist() throws Exception {
        HttpResponse<String> answer = post("tools/call", "payBill", "{\"name\":\"payBill\",\"arguments\":{}," + FOR_1042 + "}");

        // Before the server had tokens this was a protocol error, "Unknown tool". Now the caller cannot tell
        // a tool that is missing from one that is forbidden, and that is intended.
        assertThat(answer.statusCode()).isEqualTo(403);
        assertThat(answer.headers().firstValue("WWW-Authenticate").orElse("")).contains("insufficient_scope");
        assertThat(answer.body()).isEmpty();
    }

    @Test
    void aClientOfTheOlderGenerationIsRefusedForAHeaderItNeverHeardOf() throws Exception {
        // What such a client really sends first: a handshake, and none of the headers of 2026-07-28.
        HttpRequest hello = HttpRequest.newBuilder(URI.create("http://localhost:" + this.port + "/mcp"))
            .header("Content-Type", "application/json")
            .header("Accept", "application/json, text/event-stream")
            // Without a token the answer would be 401, whatever the client speaks: the token is checked first.
            .header("Authorization", "Bearer " + TestTokens.of("an-old-host", "bills:read"))
            .POST(HttpRequest.BodyPublishers.ofString("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{"
                    + "\"protocolVersion\":\"2025-11-25\",\"capabilities\":{},\"clientInfo\":{\"name\":\"old\",\"version\":\"1\"}}}"))
            .build();

        HttpResponse<String> answer = this.http.send(hello, HttpResponse.BodyHandlers.ofString());

        // The error names the first thing that is missing. It does not say "you are too old".
        assertThat(answer.statusCode()).isEqualTo(400);
        assertThat(answer.body()).contains("\"code\":-32020", "Missing required header: Mcp-Method");
    }

    private HttpResponse<String> call(String arguments, String meta) throws Exception {
        return post("tools/call", "recentBills", "{\"name\":\"recentBills\",\"arguments\":" + arguments + "," + meta + "}");
    }

    private HttpResponse<String> post(String method, String name, String params) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + this.port + "/mcp"))
            .header("Content-Type", "application/json")
            .header("Accept", "application/json, text/event-stream")
            .header("MCP-Protocol-Version", "2026-07-28")
            .header("Mcp-Method", method)
            // A host that may call every tool. Who may call what is the subject of WhoMayCallTest.
            .header("Authorization", "Bearer " + TestTokens.of("a-test-host", "bills:read", "bills:detail"))
            .POST(HttpRequest.BodyPublishers
                .ofString("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"" + method + "\",\"params\":" + params + "}"));
        if (name != null) {
            request.header("Mcp-Name", name);
        }
        return this.http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

}
