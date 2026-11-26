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

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * Lab s12, part 4. Copy this file to nimbus-tools/src/test/java/mobile/nimbus/tools/ and make it
 * pass by adding a tool called unpaidBills to BillTools. Change nothing in this file.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class LabUnpaidBillsTest {

    static final String PROTOCOL = "\"io.modelcontextprotocol/protocolVersion\":\"2026-07-28\","
            + "\"io.modelcontextprotocol/clientCapabilities\":{}";

    @LocalServerPort
    int port;

    @MockitoBean
    Billing billing;

    private final HttpClient http = HttpClient.newHttpClient();

    private static Bill bill(int id, String period, String amount, String status) {
        return new Bill(id, period, new BigDecimal(amount), period + "-28", status, List.of());
    }

    @Test
    void theToolIsListedWithAResultSchemaAndSaysThatItOnlyReads() throws Exception {
        String list = post("tools/list", null, "{\"_meta\":{" + PROTOCOL + "}}").body();
        String tool = list.substring(list.indexOf("\"name\":\"unpaidBills\""));
        tool = tool.substring(0, tool.indexOf("\"openWorldHint\""));

        assertThat(tool).contains("\"outputSchema\"", "\"readOnlyHint\":true", "\"destructiveHint\":false");
        // Whose bills are meant is not an argument.
        assertThat(tool).doesNotContain("customerId");
    }

    @Test
    void itReturnsTheBillsThatAreNotPaidOldestFirstAsTextAndAsData() throws Exception {
        given(this.billing.lastBills(1042, 3)).willReturn(List.of(bill(90101, "2026-08", "588.82", "PAID"),
                bill(90214, "2026-09", "588.82", "UNPAID"), bill(90311, "2026-10", "1249.62", "UNPAID")));

        String answer = call("\"mobile.nimbus/customerId\":1042,").body();

        assertThat(answer).contains("\"isError\":false", "\"structuredContent\":[{\"billId\":90214");
        assertThat(answer).contains("90311").doesNotContain("90101");
    }

    @Test
    void aCustomerWhoOwesNothingGetsAnEmptyListAndNoError() throws Exception {
        given(this.billing.lastBills(1042, 3)).willReturn(List.of(bill(90101, "2026-08", "588.82", "PAID")));

        String answer = call("\"mobile.nimbus/customerId\":1042,").body();

        assertThat(answer).contains("\"isError\":false", "\"structuredContent\":[]");
    }

    @Test
    void withoutACustomerItRefusesAndBillingIsNotAsked() throws Exception {
        String answer = call("").body();

        assertThat(answer).contains("\"isError\":true", "does not say which customer");
    }

    @Test
    void whenBillingBreaksTheCallerGetsTheSentenceOfTheContractAndNothingElse() throws Exception {
        given(this.billing.lastBills(anyInt(), anyInt())).willThrow(new IllegalStateException("jdbc:postgresql://db.internal:5432"));

        String answer = call("\"mobile.nimbus/customerId\":1042,").body();

        assertThat(answer).contains("\"isError\":true", BillTools.UNAVAILABLE).doesNotContain("db.internal");
    }

    private HttpResponse<String> call(String customer) throws Exception {
        return post("tools/call", "unpaidBills", "{\"name\":\"unpaidBills\",\"arguments\":{},\"_meta\":{" + customer + PROTOCOL + "}}");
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
