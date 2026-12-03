package mobile.nimbus.tools;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import mobile.nimbus.lines.Line;
import mobile.nimbus.lines.Line.Reason;
import mobile.nimbus.lines.Line.State;
import mobile.nimbus.lines.LineAnswer;
import mobile.nimbus.lines.Lines;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * The line tool as a host meets it, over HTTP. The package that talks to the old systems is a
 * mock, so these tests need nothing else to be running.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class LineToolsTest {

    static final String PROTOCOL = "\"io.modelcontextprotocol/protocolVersion\":\"2026-07-28\","
            + "\"io.modelcontextprotocol/clientCapabilities\":{}";

    @LocalServerPort
    int port;

    @MockitoBean
    Billing billing;

    @MockitoBean
    Lines lines;

    private final HttpClient http = HttpClient.newHttpClient();

    @DynamicPropertySource
    static void theServerTrustsTheKeyOfTheTests(DynamicPropertyRegistry registry) {
        TestTokens.trustedBy(registry);
    }

    @Test
    void theToolAnswersInOurWordsAndWithFourDigitsOfTheNumber() throws Exception {
        given(this.lines.of(1105))
            .willReturn(new LineAnswer.Known(new Line("1105", State.BARRED, Reason.UNPAID_BILL, LocalDate.parse("2026-10-21")),
                    Instant.parse("2026-11-27T04:00:00.123Z")));

        String answer = call(1105, "lines:read").body();

        assertThat(answer).contains("\"isError\":false", "\"structuredContent\":{\"numberEnding\":\"1105\",\"state\":\"BARRED\",\"reason\":\"UNPAID_BILL\",\"barredSince\":\"2026-10-21\"}");
        assertThat(answer).doesNotContain("msisdn", "+91");
        // Nothing that differs from one call to the next: see the comment at LineStatus.
        assertThat(answer).doesNotContain("asOf", "2026-11-27");
    }

    @Test
    void aReasonThatOnlyAnAdviserMaySayComesOutWithoutADay() throws Exception {
        given(this.lines.of(1105)).willReturn(new LineAnswer.Known(new Line("1105", State.BARRED, Reason.ASK_AN_ADVISER, null),
                Instant.parse("2026-11-27T04:00:00Z")));

        String answer = call(1105, "lines:read").body();

        assertThat(answer).contains("\"reason\":\"ASK_AN_ADVISER\",\"barredSince\":\"\"").doesNotContain("FR", "fraud");
    }

    @Test
    void aCustomerThatNobodyKnowsIsRefused() throws Exception {
        given(this.lines.of(4711)).willReturn(new LineAnswer.NoSuchCustomer());

        String answer = call(4711, "lines:read").body();

        assertThat(answer).contains("\"isError\":true", "This customer is not known.");
    }

    @Test
    void aBusyNetworkIsASentenceThatSaysWhenToAskAgain() throws Exception {
        given(this.lines.of(1042)).willReturn(new LineAnswer.Busy());

        String answer = call(1042, "lines:read").body();

        assertThat(answer).contains("\"isError\":true", "ask again in a minute").doesNotContain("PRV", "503");
        // See the comment in Refusal: the sentence is sent once.
        assertThat(answer.split("The network's system is busy", -1)).hasSize(2);
    }

    @Test
    void noAnswerIsTheSentenceOfSectionTwelve() throws Exception {
        given(this.lines.of(1042)).willReturn(new LineAnswer.Unavailable());

        String answer = call(1042, "lines:read").body();

        assertThat(answer).contains("\"isError\":true", BillTools.UNAVAILABLE);
    }

    @Test
    void aHostThatMayReadBillsMayNotReadLines() throws Exception {
        HttpResponse<String> answer = call(1042, "bills:read");

        assertThat(answer.statusCode()).isEqualTo(403);
        assertThat(answer.headers().firstValue("WWW-Authenticate").orElse("")).contains("insufficient_scope", "scope=\"lines:read\"");
        verifyNoInteractions(this.lines);
    }

    @Value("${nimbus.lines.remember}")
    Duration remember;

    @Test
    void theDescriptionSaysThatAnAnswerCanBeAMinuteOldAndThePropertyKeepsToIt() {
        // The description is read by the model. If the memory is made longer, the description must change with it.
        assertThat(this.remember).isLessThanOrEqualTo(Duration.ofMinutes(1));
    }

    private HttpResponse<String> call(int customer, String... scopes) throws Exception {
        return callWithMeta(customer, "", scopes);
    }

    /** A call whose _meta has the entries of meta as well, each with a comma in front. */
    private HttpResponse<String> callWithMeta(int customer, String meta, String... scopes) throws Exception {
        String body = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"lineStatus\",\"arguments\":{},"
                + "\"_meta\":{\"mobile.nimbus/customerId\":" + customer + meta + "," + PROTOCOL + "}}}";
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + this.port + "/mcp"))
            .header("Content-Type", "application/json")
            .header("Accept", "application/json, text/event-stream")
            .header("MCP-Protocol-Version", "2026-07-28")
            .header("Mcp-Method", "tools/call")
            .header("Mcp-Name", "lineStatus")
            .header("Authorization", "Bearer " + TestTokens.of("a-test-host", scopes))
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build();
        return this.http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void aHostThatSaysHowLongItWaitsIsAnsweredWithinThatWait() throws Exception {
        given(this.lines.of(eq(1042), any(Duration.class))).willReturn(new LineAnswer.Busy());

        callWithMeta(1042, ",\"mobile.nimbus/budgetMillis\":1500", "lines:read");

        ArgumentCaptor<Duration> waits = ArgumentCaptor.forClass(Duration.class);
        verify(this.lines).of(eq(1042), waits.capture());
        assertThat(waits.getValue()).isBetween(Duration.ofMillis(1000), Duration.ofMillis(1500));
    }

    @Test
    void aBugInsideThePackageIsStillTheSentenceOfSectionTwelve() throws Exception {
        given(this.lines.of(1042)).willThrow(new IllegalStateException("a bug of ours"));

        String answer = call(1042, "lines:read").body();

        assertThat(answer).contains("\"isError\":true", BillTools.UNAVAILABLE).doesNotContain("a bug of ours");
    }

}
