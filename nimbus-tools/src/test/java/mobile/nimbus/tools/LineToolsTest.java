package mobile.nimbus.tools;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verifyNoInteractions;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Optional;

import mobile.nimbus.lines.Customers;
import mobile.nimbus.lines.Customers.Customer;
import mobile.nimbus.lines.Provisioning;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.ws.client.WebServiceIOException;

/**
 * The line tool as a host meets it, over HTTP. The two systems behind it are mocks, so these
 * tests need nothing else to be running.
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
    Customers customers;

    @MockitoBean
    Provisioning provisioning;

    private final HttpClient http = HttpClient.newHttpClient();

    @DynamicPropertySource
    static void theServerTrustsTheKeyOfTheTests(DynamicPropertyRegistry registry) {
        TestTokens.trustedBy(registry);
    }

    @Test
    void theToolPassesOnWhatTheTwoSystemsSay() throws Exception {
        given(this.customers.byId(1105)).willReturn(Optional.of(new Customer(1105, "Farah Qureshi", "+915550101105", "PP-299", "S")));
        given(this.provisioning.lineStatus("+915550101105")).willReturn("BARRED");

        String answer = call(1105, "lines:read").body();

        assertThat(answer).contains("\"isError\":false", "\"structuredContent\":{\"msisdn\":\"+915550101105\",\"lineStatus\":\"BARRED\"}");
    }

    @Test
    void aCustomerThatNobodyKnowsIsRefusedAndTheNetworkIsNotAsked() throws Exception {
        given(this.customers.byId(4711)).willReturn(Optional.empty());

        String answer = call(4711, "lines:read").body();

        assertThat(answer).contains("\"isError\":true", "This customer is not known.");
        verifyNoInteractions(this.provisioning);
    }

    @Test
    void whenTheNetworkDoesNotAnswerTheCallerGetsTheSentenceOfSectionTwelve() throws Exception {
        given(this.customers.byId(1042)).willReturn(Optional.of(new Customer(1042, "Meera Iyer", "+915550101042", "PP-499", "A")));
        given(this.provisioning.lineStatus("+915550101042")).willThrow(new WebServiceIOException("I/O error: Request cancelled"));

        String answer = call(1042, "lines:read").body();

        assertThat(answer).contains("\"isError\":true", BillTools.UNAVAILABLE).doesNotContain("I/O", "cancelled");
    }

    @Test
    void aHostThatMayReadBillsMayNotReadLines() throws Exception {
        HttpResponse<String> answer = call(1042, "bills:read");

        assertThat(answer.statusCode()).isEqualTo(403);
        assertThat(answer.headers().firstValue("WWW-Authenticate").orElse("")).contains("insufficient_scope", "scope=\"lines:read\"");
        verifyNoInteractions(this.customers, this.provisioning);
    }

    private HttpResponse<String> call(int customer, String... scopes) throws Exception {
        String body = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"lineStatus\",\"arguments\":{},"
                + "\"_meta\":{\"mobile.nimbus/customerId\":" + customer + "," + PROTOCOL + "}}}";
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

}
