package mobile.nimbus.tools;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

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

/**
 * Section 17: a host says how long it will wait, and this server starts no write to billing that
 * could end after that. The write takes at most 5 seconds here, as in the properties.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class DeadlineTest {

    static final String ROAMING = "{\"billId\":90311,\"chargeCode\":\"ROAM\",\"amount\":399.00,\"reason\":\"Did not travel.\"}";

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
    void billingHasTheBill() {
        given(this.billing.charges(90311)).willReturn(List.of(
                new Charge(1042, 90311, 2, "ROAM", "International roaming pack, 7 days", new BigDecimal("399.00"))));
        given(this.billing.written(anyInt(), anyString())).willReturn(Optional.empty());
    }

    @Test
    void aHostThatWaitsLessThanAWriteCanTakeIsToldThatNothingWasWrittenAndBillingIsNotAsked() throws Exception {
        String answer = call(4_000);

        assertThat(answer).contains("\"isError\":true", CreditTools.NO_TIME);
        verifyNoInteractions(this.billing);
    }

    @Test
    void whenReadingBillingUsesUpTheWaitTheWriteIsNotStarted() throws Exception {
        // Each answer of billing takes 400 ms. Two reads, and less than 5 seconds are left of 5.6.
        given(this.billing.charges(90311)).willAnswer(call -> {
            Thread.sleep(400);
            return List.of(new Charge(1042, 90311, 2, "ROAM", "International roaming pack, 7 days", new BigDecimal("399.00")));
        });
        given(this.billing.creditsOn(90311, 2)).willAnswer(call -> {
            Thread.sleep(400);
            return List.of();
        });

        String answer = call(5_600);

        assertThat(answer).contains("\"isError\":true", CreditTools.NO_TIME);
        verify(this.billing).charges(90311);
        verify(this.billing, never()).credit(anyInt(), anyInt(), any(), anyString(), anyString(), anyString());
    }

    @Test
    void withTimeEnoughLeftTheCreditIsWritten() throws Exception {
        String answer = call(9_000);

        assertThat(answer).contains("\"isError\":false", "APPLIED");
        verify(this.billing).credit(90311, 2, new BigDecimal("399.00"), "Did not travel.", "credit-desk for asha.k", "ref-1");
    }

    private String call(long budgetMillis) throws Exception {
        String body = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"applyCredit\",\"arguments\":"
                + ROAMING + ",\"_meta\":{\"mobile.nimbus/approvedBy\":\"asha.k\",\"mobile.nimbus/reference\":\"ref-1\","
                + "\"mobile.nimbus/budgetMillis\":" + budgetMillis + ",\"mobile.nimbus/customerId\":1042,"
                + "\"io.modelcontextprotocol/protocolVersion\":\"2026-07-28\",\"io.modelcontextprotocol/clientCapabilities\":{}}}}";
        return this.http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + this.port + "/mcp"))
            .header("Content-Type", "application/json")
            .header("Accept", "application/json, text/event-stream")
            .header("MCP-Protocol-Version", "2026-07-28")
            .header("Mcp-Method", "tools/call")
            .header("Mcp-Name", "applyCredit")
            .header("Authorization", "Bearer " + TestTokens.of("credit-desk", "credits:apply"))
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build(), HttpResponse.BodyHandlers.ofString()).body();
    }

}
