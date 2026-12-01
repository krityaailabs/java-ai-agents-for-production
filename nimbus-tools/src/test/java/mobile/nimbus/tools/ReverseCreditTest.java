package mobile.nimbus.tools;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Optional;

import mobile.nimbus.tools.Billing.Charge;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** Section 17: the tool that takes a credit back, by the reference under which it was written. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class ReverseCreditTest {

    @LocalServerPort
    int port;

    @MockitoBean
    Billing billing;

    private final HttpClient http = HttpClient.newHttpClient();

    @DynamicPropertySource
    static void theServerTrustsTheKeyOfTheTests(DynamicPropertyRegistry registry) {
        TestTokens.trustedBy(registry);
    }

    @BeforeEach
    void billingHasTheBillAndTheCredit() {
        given(this.billing.charges(90311)).willReturn(List.of(
                new Charge(1042, 90311, 2, "ROAM", "International roaming pack, 7 days", new BigDecimal("399.00"))));
        given(this.billing.reverse(90311, "ref-1", "Given twice.", "credit-desk for asha.k", "ref-1/reversal"))
            .willReturn(new Billing.Credited(new BigDecimal("-199.50"), "ref-1/reversal"));
        // The credit to take back, on its line: the reversal goes on the same one.
        given(this.billing.written(90311, "ref-1")).willReturn(Optional.of(
                new Charge(1042, 90311, 2, "ROAM", "International roaming pack, 7 days", new BigDecimal("199.50"))));
    }

    @Test
    void theCreditIsTakenBackUnderANameMadeFromItsOwnReference() throws Exception {
        String answer = call(1042, TestTokens.of("credit-desk", "credits:apply"));

        assertThat(answer).contains("\"isError\":false", "REVERSED", "-199.5", "ROAM");
        verify(this.billing).reverse(90311, "ref-1", "Given twice.", "credit-desk for asha.k", "ref-1/reversal");
    }

    @Test
    void aCreditThatBillingWillNotTakeBackIsANoAndNothingChanged() throws Exception {
        willThrow(new Billing.NotTaken(409)).given(this.billing).reverse(anyInt(), anyString(), anyString(), anyString(), anyString());

        assertThat(call(1042, TestTokens.of("credit-desk", "credits:apply"))).contains("\"isError\":true", CreditTools.NOT_REVERSED);
    }

    @Test
    void aBillOfAnotherCustomerIsNotTouched() throws Exception {
        assertThat(call(1105, TestTokens.of("credit-desk", "credits:apply"))).contains("This customer has no bill with id 90311");
        verify(this.billing, never()).reverse(anyInt(), anyString(), anyString(), anyString(), anyString());
    }

    @Test
    void theModelsHostCannotTakeACreditBack() throws Exception {
        HttpResponse<String> answer = send(1042, TestTokens.of("selfservice-app", "bills:read", "credits:propose"));

        assertThat(answer.statusCode()).isEqualTo(403);
        verify(this.billing, never()).reverse(anyInt(), anyString(), anyString(), anyString(), anyString());
    }

    private String call(int customer, String token) throws Exception {
        return send(customer, token).body();
    }

    private HttpResponse<String> send(int customer, String token) throws Exception {
        String body = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"reverseCredit\",\"arguments\":"
                + "{\"billId\":90311,\"reason\":\"Given twice.\"},\"_meta\":{\"mobile.nimbus/approvedBy\":\"asha.k\","
                + "\"mobile.nimbus/reference\":\"ref-1\",\"mobile.nimbus/customerId\":" + customer + ","
                + "\"io.modelcontextprotocol/protocolVersion\":\"2026-07-28\",\"io.modelcontextprotocol/clientCapabilities\":{}}}}";
        return this.http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + this.port + "/mcp"))
            .header("Content-Type", "application/json")
            .header("Accept", "application/json, text/event-stream")
            .header("MCP-Protocol-Version", "2026-07-28")
            .header("Mcp-Method", "tools/call")
            .header("Mcp-Name", "reverseCredit")
            .header("Authorization", "Bearer " + token)
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build(), HttpResponse.BodyHandlers.ofString());
    }

}
