package mobile.nimbus.tools;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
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

import mobile.nimbus.tools.Billing.Charge;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.client.ResourceAccessException;

/**
 * The tool that changes data, and the tool that proposes the change. Two things are tested: who may call it at all, over HTTP as a
 * caller would, and what it will not do for anybody.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class CreditToolsTest {

    static final String ROAMING = "{\"billId\":90311,\"chargeCode\":\"ROAM\",\"amount\":399.00,\"reason\":\"Did not travel.\"}";

    @LocalServerPort
    int port;

    @MockitoBean
    Billing billing;

    @Autowired
    CreditTools credits;

    private final HttpClient http = HttpClient.newHttpClient();

    @DynamicPropertySource
    static void theServerTrustsTheKeyOfTheTests(DynamicPropertyRegistry registry) {
        TestTokens.trustedBy(registry);
    }

    /** Bill 90311 of customer 1042 as billing has it, and a bill of customer 1163 with a charge above the limit. */
    @BeforeEach
    void billingHasTwoBills() {
        given(this.billing.charges(90311)).willReturn(List.of(
                new Charge(1042, 90311, 1, "RC", "Monthly plan PP-499", new BigDecimal("499.00")),
                new Charge(1042, 90311, 2, "ROAM", "International roaming pack, 7 days", new BigDecimal("399.00")),
                new Charge(1042, 90311, 3, "DATA", "Data add-on 20 GB", new BigDecimal("161.00")),
                new Charge(1042, 90311, 4, "TAX", "Tax at 18%", new BigDecimal("190.62"))));
        given(this.billing.charges(90104)).willReturn(List.of(
                new Charge(1163, 90104, 1, "RC", "Monthly plan PP-1199", new BigDecimal("1199.00")),
                new Charge(1163, 90104, 2, "TAX", "Tax at 18%", new BigDecimal("215.82"))));
    }

    @Test
    void aTokenWithTheScopeWritesTheCreditAndBillingIsToldWhoAsked() throws Exception {
        HttpResponse<String> answer = call(ROAMING, 1042, TestTokens.of("credit-desk", "credits:apply"));

        assertThat(answer.statusCode()).isEqualTo(200);
        assertThat(answer.body()).contains("\"isError\":false", "\\\"status\\\":\\\"APPLIED\\\"", "\\\"amount\\\":399.0");
        verify(this.billing).credit(90311, 2, new BigDecimal("399.00"), "Did not travel.", "credit-desk for asha.k", "ref-1");
    }

    @Test
    void aCreditThatNamesNobodyWhoApprovedItIsNotWrittenWhateverTheTokenAllows() throws Exception {
        String body = call("applyCredit", ROAMING, 1042, TestTokens.of("credit-desk", "credits:apply"), "").body();

        assertThat(body).contains("\"isError\":true", "This request does not say who approved it.");
        verify(this.billing, never()).credit(anyInt(), anyInt(), any(), anyString(), anyString(), anyString());
    }

    @Test
    void anAssistantsTokenCannotWriteACreditHoweverItsModelAsks() throws Exception {
        HttpResponse<String> answer = call(ROAMING, 1042, TestTokens.of("selfservice-app", "bills:read"));

        assertThat(answer.statusCode()).isEqualTo(403);
        assertThat(answer.headers().firstValue("WWW-Authenticate").orElse("")).contains("insufficient_scope",
                "scope=\"credits:apply\"");
        verify(this.billing, never()).credit(anyInt(), anyInt(), any(), anyString(), anyString(), anyString());
    }

    @Test
    void aProposalIsCheckedLikeACreditAndWritesNothing() throws Exception {
        HttpResponse<String> answer = call("proposeCredit", ROAMING, 1042, TestTokens.of("selfservice-app", "bills:read", "credits:propose"));

        assertThat(answer.statusCode()).isEqualTo(200);
        assertThat(answer.body()).contains("\"isError\":false", "\\\"chargeAmount\\\":399.0", "\\\"amount\\\":399.0",
                "\\\"description\\\":\\\"International roaming pack, 7 days\\\"");
        verify(this.billing, never()).credit(anyInt(), anyInt(), any(), anyString(), anyString(), anyString());
    }

    @Test
    void aProposalThatBreaksARuleIsRefusedWithTheSameSentenceAsTheCreditWouldBe() throws Exception {
        String tax = "{\"billId\":90311,\"chargeCode\":\"TAX\",\"amount\":190.62,\"reason\":\"Wants the tax back.\"}";

        String answer = call("proposeCredit", tax, 1042, TestTokens.of("selfservice-app", "credits:propose")).body();

        assertThat(answer).contains("\"isError\":true", "Tax is not credited by itself");
    }

    @Test
    void theScopeForProposingIsNotTheScopeForWriting() throws Exception {
        HttpResponse<String> answer = call(ROAMING, 1042, TestTokens.of("selfservice-app", "bills:read", "credits:propose"));

        assertThat(answer.statusCode()).isEqualTo(403);
        verify(this.billing, never()).credit(anyInt(), anyInt(), any(), anyString(), anyString(), anyString());
    }

    @Test
    void aCreditWithoutAReferenceOfItsOwnIsNotWritten() throws Exception {
        String body = call("applyCredit", ROAMING, 1042, TestTokens.of("credit-desk", "credits:apply"),
                "\"mobile.nimbus/approvedBy\":\"asha.k\",").body();

        assertThat(body).contains("\"isError\":true", "This request has no reference of its own.");
        verify(this.billing, never()).credit(anyInt(), anyInt(), any(), anyString(), anyString(), anyString());
    }

    @Test
    void theSameCallAgainGoesToBillingAgainUnderTheSameReferenceAndBillingDecidesThatItIsOne() throws Exception {
        call(ROAMING, 1042, TestTokens.of("credit-desk", "credits:apply"));
        call(ROAMING, 1042, TestTokens.of("credit-desk", "credits:apply"));

        // This server keeps no list of what it has done. The reference travels, and the one who writes is the one who remembers.
        verify(this.billing, org.mockito.Mockito.times(2)).credit(eq(90311), eq(2), any(), anyString(), anyString(), eq("ref-1"));
    }

    @Test
    void aSecondTryForACreditThatBillingHasIsAnsweredAsAppliedEvenWhenTheRulesWouldNowSayNo() throws Exception {
        // Billing has the credit under this reference: 450 for the monthly plan, which is above no rule's limit by itself.
        given(this.billing.written(90311, "ref-1"))
            .willReturn(java.util.Optional.of(new Charge(1042, 90311, 2, "ROAM", "International roaming pack, 7 days", new BigDecimal("399.00"))));
        // And the bill has changed since: the charge is no longer on it, so the rules would refuse.
        given(this.billing.charges(90311)).willReturn(List.of(new Charge(1042, 90311, 1, "RC", "Monthly plan PP-499", new BigDecimal("499.00"))));

        String answer = call(ROAMING, 1042, TestTokens.of("credit-desk", "credits:apply")).body();

        assertThat(answer).contains("\"isError\":false", "\\\"status\\\":\\\"APPLIED\\\"", "\\\"amount\\\":399.0");
        verify(this.billing, never()).credit(anyInt(), anyInt(), any(), anyString(), anyString(), anyString());
    }

    @Test
    void aCreditThatBillingReadAndDidNotTakeIsARefusalAndNotAFailure() throws Exception {
        willThrow(new Billing.NotTaken(409)).given(this.billing).credit(anyInt(), anyInt(), any(), anyString(), anyString(), anyString());

        String answer = call(ROAMING, 1042, TestTokens.of("credit-desk", "credits:apply")).body();

        // Not the sentence for "cannot be fetched": the caller must not try this again.
        assertThat(answer).contains("\"isError\":true", "Billing did not take this credit. Nothing was written.").doesNotContain(BillTools.UNAVAILABLE);
    }

    @Test
    void theResultHasNoNumberOfBillingsInIt() throws Exception {
        String answer = call(ROAMING, 1042, TestTokens.of("credit-desk", "credits:apply")).body();

        // What a model is told must be the same every time, and must hold nothing it has no use for.
        assertThat(answer).doesNotContain("adjId", "adjustment", "lineNo");
    }

    @Test
    void aBillOfAnotherCustomerIsABillThatDoesNotExist() {
        assertThatThrownBy(() -> this.credits.allowed(1105, 90311, "ROAM", new BigDecimal("399.00"), "x"))
            .isInstanceOf(Refusal.class)
            .hasMessage("This customer has no bill with id 90311");
        assertThatThrownBy(() -> this.credits.allowed(1042, 99999, "ROAM", new BigDecimal("399.00"), "x"))
            .hasMessage("This customer has no bill with id 99999");
    }

    @Test
    void aChargeThatIsNotOnTheBillAndTaxByItselfAreRefused() {
        assertThatThrownBy(() -> this.credits.allowed(1042, 90311, "LATE", new BigDecimal("100.00"), "x"))
            .hasMessage("Bill 90311 has no charge with the code LATE");
        assertThatThrownBy(() -> this.credits.allowed(1042, 90311, null, new BigDecimal("100.00"), "x"))
            .isInstanceOf(Refusal.class)
            .hasMessageStartingWith("Name the charge");
        assertThatThrownBy(() -> this.credits.allowed(1042, 90311, "TAX", new BigDecimal("190.62"), "x"))
            .hasMessageStartingWith("Tax is not credited by itself");
    }

    @Test
    void anAmountMustBeMoreThanNothingAndNotMoreThanTheCharge() {
        for (String amount : List.of("0", "-5", "399.01", "1.005")) {
            assertThatThrownBy(() -> this.credits.allowed(1042, 90311, "ROAM", new BigDecimal(amount), "x")).as(amount)
                .isInstanceOf(Refusal.class)
                .hasMessageContaining("at most 399.00");
        }
        assertThat(this.credits.allowed(1042, 90311, "roam", new BigDecimal("0.01"), "x").lineNo()).isEqualTo(2);
        assertThat(this.credits.allowed(1042, 90311, "ROAM", new BigDecimal("399"), "x").lineNo()).isEqualTo(2);
        assertThat(this.credits.allowed(1042, 90311, "ROAM", new BigDecimal("100.000"), "x").lineNo()).isEqualTo(2);
    }

    @Test
    void earlierCreditsOnTheChargeCountAndTheSecondProposalForOneChargeIsRefused() {
        // One credit of 399 on the roaming pack is in billing already: a first proposal that was approved.
        given(this.billing.creditsOn(90311, 2)).willReturn(List.of(new Billing.Credited(new BigDecimal("399.00"), "an-earlier-one")));

        assertThatThrownBy(() -> this.credits.allowed(1042, 90311, "ROAM", new BigDecimal("399.00"), "x"))
            .isInstanceOf(Refusal.class)
            .hasMessage("The charge ROAM on bill 90311 has been credited with 399.00 already. At most 0.00 more can be credited.");
        // Another charge of the same bill is not touched by it.
        assertThat(this.credits.allowed(1042, 90311, "DATA", new BigDecimal("161.00"), "x").lineNo()).isEqualTo(3);
    }

    @Test
    void aSecondTryThatStartedBeforeTheFirstWasWrittenIsNotRefusedForTheFirstOnesOwnCredit() throws Exception {
        // The second try asked billing for its reference before the first try's row was there, and found nothing.
        // By the time it adds up the line, the first try has written: 399 under this very reference.
        given(this.billing.creditsOn(90311, 2)).willReturn(List.of(new Billing.Credited(new BigDecimal("399.00"), "ref-1")));

        String answer = call(ROAMING, 1042, TestTokens.of("credit-desk", "credits:apply")).body();

        // Not refused: it goes to billing under the same reference, and billing answers it from the row it has.
        assertThat(answer).contains("\"isError\":false");
        verify(this.billing).credit(90311, 2, new BigDecimal("399.00"), "Did not travel.", "credit-desk for asha.k", "ref-1");
    }

    @Test
    void whatIsLeftOfAChargeCanStillBeCredited() {
        given(this.billing.creditsOn(90311, 2))
            .willReturn(List.of(new Billing.Credited(new BigDecimal("100.00"), "one"), new Billing.Credited(new BigDecimal("50.00"), "two")));

        assertThat(this.credits.allowed(1042, 90311, "ROAM", new BigDecimal("249.00"), "x").lineNo()).isEqualTo(2);
        assertThatThrownBy(() -> this.credits.allowed(1042, 90311, "ROAM", new BigDecimal("249.01"), "x"))
            .hasMessageContaining("At most 249.00 more");
    }

    @Test
    void aCreditAboveTheLimitOfThisServerIsAPersonsWork() {
        assertThatThrownBy(() -> this.credits.allowed(1163, 90104, "RC", new BigDecimal("500.01"), "x"))
            .hasMessageContaining("more than 500.00 rupees cannot be given here");
        assertThat(this.credits.allowed(1163, 90104, "RC", new BigDecimal("500.00"), "x").lineNo()).isEqualTo(1);
    }

    @Test
    void aReasonIsNeededAndItIsOneSentence() {
        assertThatThrownBy(() -> this.credits.allowed(1042, 90311, "ROAM", new BigDecimal("399.00"), " "))
            .hasMessageContaining("reason");
        assertThatThrownBy(() -> this.credits.allowed(1042, 90311, "ROAM", new BigDecimal("399.00"), "x".repeat(201)))
            .hasMessageContaining("reason");
    }

    @Test
    void whenBillingFailsWhileWritingTheCallerGetsASentenceAndNothingOfTheFailure() throws Exception {
        willThrow(new ResourceAccessException("I/O error on POST request for \"http://billing.internal:8082/bills/90311/credits\""))
            .given(this.billing).credit(anyInt(), anyInt(), any(), anyString(), anyString(), anyString());

        String answer = call(ROAMING, 1042, TestTokens.of("credit-desk", "credits:apply")).body();

        assertThat(answer).contains("\"isError\":true", BillTools.UNAVAILABLE).doesNotContain("billing.internal", "I/O");
    }

    private HttpResponse<String> call(String arguments, int customer, String token) throws Exception {
        return call("applyCredit", arguments, customer, token);
    }

    private HttpResponse<String> call(String tool, String arguments, int customer, String token) throws Exception {
        return call(tool, arguments, customer, token, "\"mobile.nimbus/approvedBy\":\"asha.k\",\"mobile.nimbus/reference\":\"ref-1\",");
    }

    /** @param approved the entry of _meta that names who approved, or nothing */
    private HttpResponse<String> call(String tool, String arguments, int customer, String token, String approved)
            throws Exception {
        String body = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"" + tool + "\",\"arguments\":"
                + arguments + ",\"_meta\":{" + approved + "\"mobile.nimbus/customerId\":" + customer
                + ",\"io.modelcontextprotocol/protocolVersion\":\"2026-07-28\",\"io.modelcontextprotocol/clientCapabilities\":{}}}}";
        return this.http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + this.port + "/mcp"))
            .header("Content-Type", "application/json")
            .header("Accept", "application/json, text/event-stream")
            .header("MCP-Protocol-Version", "2026-07-28")
            .header("Mcp-Method", "tools/call")
            .header("Mcp-Name", tool)
            .header("Authorization", "Bearer " + token)
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build(), HttpResponse.BodyHandlers.ofString());
    }

}
