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
 * The server as a client meets it: over HTTP, with a handshake and a session. Billing is
 * replaced by a mock, so these tests need nothing else to be running.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class ToolsServerTest {

    @LocalServerPort
    int port;

    @MockitoBean
    Billing billing;

    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void listsTheBillToolWithBothParameters() throws Exception {
        HttpResponse<String> answer = post(handshake(), "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\"}");

        assertThat(answer.statusCode()).isEqualTo(200);
        assertThat(answer.body()).contains("\"name\":\"recentBills\"", "\"required\":[\"customerId\",\"count\"]");
    }

    @Test
    void aCallReturnsTheBillsAsText() throws Exception {
        given(this.billing.lastBills(1042, 1)).willReturn(List.of(new Bill(90311, "2026-10", new BigDecimal("1249.62"),
                "2026-11-05", "UNPAID", List.of(new Line("RC", "Monthly plan PP-499", new BigDecimal("499.00"))))));

        HttpResponse<String> answer = call(handshake(), "recentBills", "{\"customerId\":1042,\"count\":1}");

        assertThat(answer.body()).contains("\"isError\":false", "\\\"billId\\\":90311", "\\\"amountDue\\\":1249.62");
    }

    @Test
    void aCountThatBillingCannotServeIsAToolErrorWithASentenceForTheModel() throws Exception {
        HttpResponse<String> answer = call(handshake(), "recentBills", "{\"customerId\":1042,\"count\":9}");

        // Not a protocol error: the request was well formed, and the tool said no.
        assertThat(answer.statusCode()).isEqualTo(200);
        assertThat(answer.body()).contains("\"isError\":true", "count must be between 1 and 3, but was 9");
    }

    @Test
    void whenBillingIsDownTheCallerGetsASentenceAndNoHostName() throws Exception {
        given(this.billing.lastBills(anyInt(), anyInt()))
            .willThrow(new ResourceAccessException("I/O error on GET request for \"http://billing.internal:8082/customers/1042/bills\""));

        HttpResponse<String> answer = call(handshake(), "recentBills", "{\"customerId\":1042,\"count\":1}");

        assertThat(answer.body()).contains("\"isError\":true", "Billing cannot be reached at the moment");
        assertThat(answer.body()).doesNotContain("billing.internal", "8082");
    }

    @Test
    void anUnknownToolIsAProtocolError() throws Exception {
        HttpResponse<String> answer = call(handshake(), "payBill", "{}");

        assertThat(answer.body()).contains("\"error\":{\"code\":-32602", "Tool not found: payBill");
    }

    @Test
    void withoutASessionTheServerRefusesTheRequest() throws Exception {
        HttpResponse<String> answer = post(null, "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\"}");

        assertThat(answer.statusCode()).isEqualTo(400);
        assertThat(answer.body()).contains("Session ID missing");
    }

    /** The two messages that open a session. Returns the id the server gave it. */
    private String handshake() throws Exception {
        HttpResponse<String> hello = post(null, "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{"
                + "\"protocolVersion\":\"2025-11-25\",\"capabilities\":{},\"clientInfo\":{\"name\":\"test\",\"version\":\"1\"}}}");
        String session = hello.headers().firstValue("Mcp-Session-Id").orElseThrow();
        post(session, "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}");
        return session;
    }

    private HttpResponse<String> call(String session, String tool, String arguments) throws Exception {
        return post(session, "{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"tools/call\",\"params\":{\"name\":\"" + tool
                + "\",\"arguments\":" + arguments + "}}");
    }

    private HttpResponse<String> post(String session, String body) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + this.port + "/mcp"))
            .header("Content-Type", "application/json")
            .header("Accept", "application/json, text/event-stream")
            .POST(HttpRequest.BodyPublishers.ofString(body));
        if (session != null) {
            request.header("Mcp-Session-Id", session).header("MCP-Protocol-Version", "2025-11-25");
        }
        return this.http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

}
