package mobile.nimbus.tools;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.BDDMockito.given;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import mobile.nimbus.lines.Line;
import mobile.nimbus.lines.Line.Reason;
import mobile.nimbus.lines.Line.State;
import mobile.nimbus.lines.LineAnswer;
import mobile.nimbus.lines.Lines;
import mobile.nimbus.tools.Billing.Bill;
import mobile.nimbus.tools.Billing.OwnedBill;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.client.ResourceAccessException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * The contract between this server and the assistants that use it: two files in
 * contracts/nimbus-tools, at the top of the repository. This test proves that the server does
 * what the files say. The assistants' tests run against a stand-in that answers from the same
 * files. So a change to a tool shows up as a change to a file that both teams read.
 *
 * To change the contract on purpose, run this test once with -Dnimbus.contract.write=true and
 * commit the files it rewrites.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class ContractTest {

    static final Path CONTRACT = Path.of("..", "contracts", "nimbus-tools");

    static final JsonMapper JSON = JsonMapper.builder().enable(SerializationFeature.INDENT_OUTPUT).build();

    static final boolean WRITE = Boolean.getBoolean("nimbus.contract.write");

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

    /** The customer for whom, in the examples, billing does not answer. */
    static final int BILLING_DOWN_FOR = 5000;

    /** Billing as the examples assume it: customer 1042 with three bills, nobody else, and no answer for customer 5000. */
    @BeforeEach
    void billingHasTheBillsOfTheExamples() throws Exception {
        List<Bill> bills = JSON.readValue(getClass().getResourceAsStream("/contract-bills-1042.json"),
                new TypeReference<List<Bill>>() {
                });
        given(this.billing.lastBills(anyInt(), anyInt())).willAnswer(call -> {
            int customerId = call.getArgument(0);
            if (customerId == BILLING_DOWN_FOR) {
                throw new ResourceAccessException("I/O error on GET request for \"http://billing.internal:8082/customers/5000/bills\"");
            }
            int count = Math.clamp((int) call.getArgument(1), 0, bills.size());
            return customerId == 1042 ? bills.subList(bills.size() - count, bills.size()) : List.of();
        });
        given(this.billing.billById(anyInt())).willAnswer(call -> bills.stream()
            .filter(bill -> bill.billId() == (int) call.getArgument(0))
            .findFirst()
            .map(bill -> new OwnedBill(1042, bill))
            .or(() -> (int) call.getArgument(0) == 90102 ? Optional.of(new OwnedBill(1105, bills.getFirst()))
                    : Optional.empty()));
        // The charge lines of those bills, numbered as billing numbers them. Bill 90102 is another customer's.
        given(this.billing.charges(anyInt())).willAnswer(call -> {
            int billId = call.getArgument(0);
            Bill found = bills.stream().filter(bill -> bill.billId() == billId).findFirst()
                .orElse(billId == 90102 ? bills.getFirst() : null);
            if (found == null) {
                return List.of();
            }
            var charges = new java.util.ArrayList<Billing.Charge>();
            for (Billing.Line line : found.lines()) {
                charges.add(new Billing.Charge(billId == 90102 ? 1105 : 1042, billId, charges.size() + 1, line.code(),
                        line.description(), line.amount()));
            }
            return charges;
        });
        given(this.billing.written(anyInt(), org.mockito.ArgumentMatchers.anyString())).willReturn(Optional.empty());
        // Section 17: billing takes back the credit of the examples, under the reversal's own name.
        given(this.billing.reverse(org.mockito.ArgumentMatchers.eq(90311), org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString()))
            .willReturn(new Billing.Credited(new java.math.BigDecimal("-399.00"), "an-example/reversal"));
        // In the examples, billing does not answer for bill 99001, as it does not for customer 5000.
        given(this.billing.charges(99001)).willThrow(new ResourceAccessException("I/O error on GET request for \"http://billing.internal:8082/bills/99001\""));
    }

    /**
     * The lines as the examples assume them. Customers 5000 to 5003 do not exist: they stand for a
     * network that does not answer, a network that is busy, a reason that only an adviser may give,
     * and a database that cannot be read. The last two have the number of customer 1105, so that an
     * assistant's recorded answers about that line can be played against these examples.
     */
    @BeforeEach
    void theLinesOfTheExamples() {
        Instant asked = Instant.parse("2026-11-27T04:00:00Z");
        given(this.lines.of(anyInt())).willReturn(new LineAnswer.NoSuchCustomer());
        given(this.lines.of(1042)).willReturn(new LineAnswer.Known(new Line("1042", State.WORKING, Reason.NONE, null), asked));
        given(this.lines.of(1288)).willReturn(new LineAnswer.Known(new Line("1288", State.CLOSED, Reason.NONE, null), asked));
        given(this.lines.of(1105)).willReturn(
                new LineAnswer.Known(new Line("1105", State.BARRED, Reason.UNPAID_BILL, LocalDate.parse("2026-10-21")), asked));
        given(this.lines.of(BILLING_DOWN_FOR)).willReturn(new LineAnswer.Unavailable());
        given(this.lines.of(5001)).willReturn(new LineAnswer.Busy());
        given(this.lines.of(5002)).willReturn(new LineAnswer.Known(new Line("1105", State.BARRED, Reason.ASK_AN_ADVISER, null), asked));
        given(this.lines.of(5003)).willReturn(new LineAnswer.Known(new Line("1105", State.BARRED, Reason.NOT_KNOWN, null), asked));
    }

    @Test
    void theToolsAreTheOnesInTheContract() throws Exception {
        JsonNode listed = post("tools/list", null, JSON.createObjectNode()).path("tools");
        Path file = CONTRACT.resolve("tools-list.json");
        if (WRITE) {
            Files.writeString(file, lines(listed));
        }

        assertThat(listed)
            .as("The tools differ from %s. If that is intended, see the comment at the top of this test.", file)
            .isEqualTo(JSON.readTree(Files.readString(file)));
    }

    @Test
    void everyExampleCallGetsTheAnswerInTheContract() throws Exception {
        Path file = CONTRACT.resolve("calls.json");
        JsonNode examples = JSON.readTree(Files.readString(file));
        for (JsonNode example : examples) {
            ObjectNode params = JSON.createObjectNode().put("name", example.path("name").asString());
            params.set("arguments", example.path("arguments"));
            // An example may name the person who approved, as a host does for a call that changes data.
            if (example.has("approvedBy")) {
                params.putObject("_meta").put(Caller.APPROVED_BY, example.path("approvedBy").asString())
                    .put(Caller.REFERENCE, "an-example");
            }
            // And how long its host waits, from section 17.
            if (example.has("budgetMillis")) {
                ((ObjectNode) params.path("_meta")).put(Caller.BUDGET, example.path("budgetMillis").asLong());
            }
            JsonNode answered = withoutWhatVaries(post("tools/call", example.path("customer"), params));
            if (WRITE) {
                ((ObjectNode) example).set("result", answered);
            }
            assertThat(answered)
                .as("%s%s for customer %s", example.path("name").asString(), example.path("arguments"),
                        example.path("customer"))
                .isEqualTo(example.path("result"));
        }
        if (WRITE) {
            Files.writeString(file, lines(examples));
        }
    }

    /** A file of the contract, with the same line endings on every operating system. */
    static String lines(JsonNode json) {
        return JSON.writeValueAsString(json).replace("\r\n", "\n") + "\n";
    }

    /** The parts of a result that are a promise: the content, the structured content and the error flag. */
    static JsonNode withoutWhatVaries(JsonNode result) {
        ObjectNode kept = JSON.createObjectNode();
        var content = kept.putArray("content");
        for (JsonNode part : result.path("content")) {
            // A refusal ends with a line break of the server's operating system. That is not part of the promise.
            content.addObject().put("type", part.path("type").asString()).put("text", part.path("text").asString().strip());
        }
        if (result.has("structuredContent")) {
            kept.set("structuredContent", result.get("structuredContent"));
        }
        kept.put("isError", result.path("isError").asBoolean());
        return kept;
    }

    private JsonNode post(String method, JsonNode customer, ObjectNode params) throws Exception {
        ObjectNode meta = params.has("_meta") ? (ObjectNode) params.get("_meta") : params.putObject("_meta");
        meta.put("io.modelcontextprotocol/protocolVersion", "2026-07-28");
        meta.putObject("io.modelcontextprotocol/clientCapabilities");
        if (customer != null && customer.isNumber()) {
            meta.put(Caller.CUSTOMER, customer.asInt());
        }
        ObjectNode body = JSON.createObjectNode().put("jsonrpc", "2.0").put("id", 1).put("method", method);
        body.set("params", params);
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + this.port + "/mcp"))
            .header("Content-Type", "application/json")
            .header("Accept", "application/json, text/event-stream")
            .header("MCP-Protocol-Version", "2026-07-28")
            .header("Mcp-Method", method)
            // A host that may call every tool. Who may call what is the subject of WhoMayCallTest.
            .header("Authorization", "Bearer " + TestTokens.of("a-test-host", "bills:read", "bills:detail", "credits:apply", "credits:propose",
                    "lines:read"))
            .POST(HttpRequest.BodyPublishers.ofString(body.toString()));
        if (params.has("name")) {
            request.header("Mcp-Name", params.get("name").asString());
        }
        HttpResponse<String> response = this.http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return JSON.readTree(response.body()).path("result");
    }

}
