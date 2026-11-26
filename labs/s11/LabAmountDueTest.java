package mobile.nimbus.tools;

import static org.assertj.core.api.Assertions.assertThat;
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

/**
 * Lab s11, part 5. Copy this file to nimbus-tools/src/test/java/mobile/nimbus/tools/ and make
 * it pass by adding a tool called amountDue to BillTools. Change nothing in this file.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class LabAmountDueTest {

    static final String META = "\"_meta\":{\"io.modelcontextprotocol/protocolVersion\":\"2026-07-28\","
            + "\"io.modelcontextprotocol/clientCapabilities\":{}}";

    @LocalServerPort
    int port;

    @MockitoBean
    Billing billing;

    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void theServerListsTheNewToolBesideTheOldOne() throws Exception {
        String list = post("tools/list", null, "{" + META + "}").body();

        assertThat(list).contains("\"name\":\"recentBills\"", "\"name\":\"amountDue\"");
        // The model has to be told the currency, as for the other tool.
        assertThat(list).containsPattern("\"name\":\"amountDue\",\"description\":\"[^\"]*rupees");
    }

    @Test
    void itReturnsWhatIsOwedAndNoChargeLines() throws Exception {
        given(this.billing.lastBills(1042, 1)).willReturn(List.of(new Bill(90311, "2026-10", new BigDecimal("1249.62"),
                "2026-11-05", "UNPAID", List.of(new Line("RC", "Monthly plan PP-499", new BigDecimal("499.00"))))));

        String answer = call("{\"customerId\":1042}").body();

        assertThat(answer).contains("\"isError\":false", "1249.62", "2026-11-05", "UNPAID");
        assertThat(answer).doesNotContain("Monthly plan");
    }

    @Test
    void aCustomerWithNoBillsIsAToolErrorWithASentence() throws Exception {
        given(this.billing.lastBills(7777, 1)).willReturn(List.of());

        HttpResponse<String> answer = call("{\"customerId\":7777}");

        assertThat(answer.statusCode()).isEqualTo(200);
        assertThat(answer.body()).contains("\"isError\":true", "no bill");
    }

    private HttpResponse<String> call(String arguments) throws Exception {
        return post("tools/call", "amountDue", "{\"name\":\"amountDue\",\"arguments\":" + arguments + "," + META + "}");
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
