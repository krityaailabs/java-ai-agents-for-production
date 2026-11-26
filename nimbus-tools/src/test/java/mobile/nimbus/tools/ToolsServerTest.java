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
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.client.ResourceAccessException;

/**
 * The server as a client meets it: over HTTP, in the 2026-07-28 revision of the protocol.
 * Billing is replaced by a mock, so these tests need nothing else to be running.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class ToolsServerTest {

    static final String META = "\"_meta\":{\"io.modelcontextprotocol/protocolVersion\":\"2026-07-28\","
            + "\"io.modelcontextprotocol/clientCapabilities\":{}}";

    @LocalServerPort
    int port;

    @MockitoBean
    Billing billing;

    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void listsTheBillToolWithBothParameters() throws Exception {
        HttpResponse<String> answer = post("tools/list", null, "{" + META + "}");

        assertThat(answer.statusCode()).isEqualTo(200);
        assertThat(answer.body()).contains("\"name\":\"recentBills\"", "\"required\":[\"customerId\",\"count\"]");
    }

    @Test
    void aCallReturnsTheBillsAsText() throws Exception {
        given(this.billing.lastBills(1042, 1)).willReturn(List.of(new Bill(90311, "2026-10", new BigDecimal("1249.62"),
                "2026-11-05", "UNPAID", List.of(new Line("RC", "Monthly plan PP-499", new BigDecimal("499.00"))))));

        HttpResponse<String> answer = call("{\"customerId\":1042,\"count\":1}");

        assertThat(answer.body()).contains("\"isError\":false", "\\\"billId\\\":90311", "\\\"amountDue\\\":1249.62");
    }

    @Test
    void aCountThatBillingCannotServeIsAToolErrorWithASentenceForTheModel() throws Exception {
        HttpResponse<String> answer = call("{\"customerId\":1042,\"count\":9}");

        // Not a protocol error: the request was well formed, and the tool said no.
        assertThat(answer.statusCode()).isEqualTo(200);
        assertThat(answer.body()).contains("\"isError\":true", "count must be between 1 and 3, but was 9");
    }

    @Test
    void whenBillingIsDownTheCallerGetsASentenceAndNoHostName() throws Exception {
        given(this.billing.lastBills(anyInt(), anyInt()))
            .willThrow(new ResourceAccessException("I/O error on GET request for \"http://billing.internal:8082/customers/1042/bills\""));

        HttpResponse<String> answer = call("{\"customerId\":1042,\"count\":1}");

        assertThat(answer.body()).contains("\"isError\":true", "Billing cannot be reached at the moment");
        assertThat(answer.body()).doesNotContain("billing.internal", "8082");
    }

    @Test
    void anUnknownToolIsAProtocolError() throws Exception {
        HttpResponse<String> answer = post("tools/call", "payBill", "{\"name\":\"payBill\",\"arguments\":{}," + META + "}");

        assertThat(answer.statusCode()).isEqualTo(400);
        assertThat(answer.body()).contains("\"error\":{\"code\":-32602", "Unknown tool: payBill");
    }

    @Test
    void aClientOfTheOlderGenerationIsRefusedForAHeaderItNeverHeardOf() throws Exception {
        // What such a client really sends first: a handshake, and none of the headers of 2026-07-28.
        HttpRequest hello = HttpRequest.newBuilder(URI.create("http://localhost:" + this.port + "/mcp"))
            .header("Content-Type", "application/json")
            .header("Accept", "application/json, text/event-stream")
            .POST(HttpRequest.BodyPublishers.ofString("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{"
                    + "\"protocolVersion\":\"2025-11-25\",\"capabilities\":{},\"clientInfo\":{\"name\":\"old\",\"version\":\"1\"}}}"))
            .build();

        HttpResponse<String> answer = this.http.send(hello, HttpResponse.BodyHandlers.ofString());

        // The error names the first thing that is missing. It does not say "you are too old".
        assertThat(answer.statusCode()).isEqualTo(400);
        assertThat(answer.body()).contains("\"code\":-32020", "Missing required header: Mcp-Method");
    }

    @Test
    void aWellFormedRequestInAnotherRevisionIsToldWhichOnesTheServerSpeaks() throws Exception {
        HttpRequest list = HttpRequest.newBuilder(URI.create("http://localhost:" + this.port + "/mcp"))
            .header("Content-Type", "application/json")
            .header("Accept", "application/json, text/event-stream")
            .header("MCP-Protocol-Version", "2025-11-25")
            .header("Mcp-Method", "tools/list")
            .POST(HttpRequest.BodyPublishers.ofString("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\",\"params\":{"
                    + META.replace("2026-07-28", "2025-11-25") + "}}"))
            .build();

        HttpResponse<String> answer = this.http.send(list, HttpResponse.BodyHandlers.ofString());

        assertThat(answer.statusCode()).isEqualTo(400);
        assertThat(answer.body()).contains("\"code\":-32022", "\"supported\":[\"2026-07-28\"]", "\"requested\":\"2025-11-25\"");
    }

    private HttpResponse<String> call(String arguments) throws Exception {
        return post("tools/call", "recentBills", "{\"name\":\"recentBills\",\"arguments\":" + arguments + "," + META + "}");
    }

    private HttpResponse<String> post(String method, String name, String params) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + this.port + "/mcp"))
            .header("Content-Type", "application/json")
            .header("Accept", "application/json, text/event-stream")
            .header("MCP-Protocol-Version", "2026-07-28")
            .header("Mcp-Method", method)
            .POST(HttpRequest.BodyPublishers
                .ofString("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"" + method + "\",\"params\":" + params + "}"));
        if (name != null) {
            request.header("Mcp-Name", name);
        }
        return this.http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

}
