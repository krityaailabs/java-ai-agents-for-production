package mobile.nimbus.assistant.meter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.List;

import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.data.SpanData;
import mobile.nimbus.assistant.BillingClient;
import mobile.nimbus.assistant.assist.BillingAsRecorded;
import mobile.nimbus.assistant.loop.ContractStandIn;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

/**
 * What a trace of ours carries, and what it must never carry. Two questions go in over HTTP,
 * as they would from a screen, and every span that would be exported is caught in memory.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = { "nimbus.replay.port=18232", "nimbus.replay.max-delay-ms=0", "management.tracing.export.enabled=true",
                "management.tracing.sampling.probability=1.0", "management.opentelemetry.tracing.export.schedule-delay=50ms" })
class TraceContentTest {

    static final String ADVISERS_QUESTION = "Why is the newest bill higher than the one before?";

    static final String CUSTOMERS_QUESTION = "Is my newest bill paid?";

    static final ContractStandIn TOOLS = ContractStandIn.start();

    @DynamicPropertySource
    static void theToolsServerIsTheStandIn(DynamicPropertyRegistry properties) {
        properties.add("nimbus.tools.url", TOOLS::url);
    }

    @AfterAll
    static void stopStandIn() {
        TOOLS.close();
    }

    @TestConfiguration
    static class CatchTheSpans {

        @Bean
        InMemorySpanExporter spans() {
            return InMemorySpanExporter.create();
        }
    }

    @MockitoBean
    BillingClient billing;

    @Autowired
    InMemorySpanExporter spans;

    @LocalServerPort
    int port;

    @BeforeEach
    void billingAnswersAsRecorded() {
        BillingAsRecorded.teach(this.billing);
        this.spans.reset();
    }

    String ask(String path, int customerId, String question) {
        return RestClient.create("http://localhost:" + this.port)
            .post()
            .uri(path)
            .contentType(MediaType.APPLICATION_JSON)
            .body("{\"customerId\": " + customerId + ", \"question\": \"" + question + "\"}")
            .retrieve()
            .body(String.class);
    }

    List<SpanData> spansOfOneTrace(String taskName) {
        await().atMost(Duration.ofSeconds(10))
            .until(() -> this.spans.getFinishedSpanItems().stream().anyMatch(span -> span.getName().equals(taskName)));
        String trace = this.spans.getFinishedSpanItems()
            .stream()
            .filter(span -> span.getName().equals(taskName))
            .findFirst()
            .orElseThrow()
            .getTraceId();
        return this.spans.getFinishedSpanItems().stream().filter(span -> span.getTraceId().equals(trace)).toList();
    }

    /** Whether the span has the other one above it, at any depth. */
    static boolean under(SpanData span, SpanData above, List<SpanData> trace) {
        for (SpanData at = span; at != null; ) {
            if (at.getSpanId().equals(above.getSpanId())) {
                return true;
            }
            String parent = at.getParentSpanId();
            at = trace.stream().filter(one -> one.getSpanId().equals(parent)).findFirst().orElse(null);
        }
        return false;
    }

    static String attribute(SpanData span, String key) {
        return span.getAttributes().asMap().entrySet().stream().filter(entry -> entry.getKey().getKey().equals(key))
            .map(entry -> String.valueOf(entry.getValue())).findFirst().orElse(null);
    }

    @Test
    void anAdvisersQuestionIsOneTraceWithItsCostOnTheTaskAndOnEveryModelCall() {
        String answer = ask("/assist", 1042, ADVISERS_QUESTION);

        List<SpanData> trace = spansOfOneTrace("task assist");
        SpanData task = trace.stream().filter(span -> span.getName().equals("task assist")).findFirst().orElseThrow();
        List<SpanData> modelCalls = trace.stream().filter(span -> span.getName().startsWith("chat ")).toList();
        assertThat(attribute(task, "feature")).isEqualTo("assist");
        assertThat(modelCalls).hasSizeGreaterThanOrEqualTo(2);
        assertThat(modelCalls).allSatisfy(call -> {
            assertThat(under(call, task, trace)).as("the model call is inside the task").isTrue();
            assertThat(Double.parseDouble(attribute(call, "nimbus.cost.usd"))).isPositive();
        });
        double sumOfCalls = modelCalls.stream().mapToDouble(call -> Double.parseDouble(attribute(call, "nimbus.cost.usd"))).sum();
        assertThat(Double.parseDouble(attribute(task, "nimbus.cost.usd"))).isCloseTo(sumOfCalls, org.assertj.core.data.Offset.offset(1e-12));
        assertThat(answer).contains("roaming");
        nothingThatWasSaid(trace, ADVISERS_QUESTION, answer);
    }

    @Test
    void aCustomersQuestionShowsTheLoopsToolCallUnderTheSameTrace() {
        String answer = ask("/selfservice", 1042, CUSTOMERS_QUESTION);

        List<SpanData> trace = spansOfOneTrace("task selfservice");
        SpanData task = trace.stream().filter(span -> span.getName().equals("task selfservice")).findFirst().orElseThrow();
        SpanData tool = trace.stream().filter(span -> span.getName().equals("tool recentBills")).findFirst().orElseThrow();
        assertThat(under(tool, task, trace)).as("the tool call, made on a thread of its own, is inside the task").isTrue();
        assertThat(trace).anySatisfy(span -> assertThat(span.getName()).isEqualTo("chat gpt-6-luna"));
        assertThat(attribute(task, "outcome")).isEqualTo("answered");
        nothingThatWasSaid(trace, CUSTOMERS_QUESTION, answer);
    }

    @Autowired
    RestClient.Builder observedClients;

    /**
     * Three of our paths have the customer's number in them, and so have our calls to billing. A client that
     * Spring observes calls one of those paths here, so there is a client span and a server span of it.
     */
    @Test
    void noSpanKeepsAnAddressWithTheCustomersNumberInIt() {
        this.observedClients.build().delete().uri("http://localhost:" + this.port + "/customers/{customerId}/conversations", 1042)
            .retrieve().toBodilessEntity();

        await().atMost(Duration.ofSeconds(10)).until(() -> this.spans.getFinishedSpanItems().size() >= 2);
        List<SpanData> spans = this.spans.getFinishedSpanItems();
        assertThat(spans).anySatisfy(span -> assertThat(attribute(span, "uri")).isEqualTo("/customers/{customerId}/conversations"));
        assertThat(spans).allSatisfy(span -> {
            assertThat(span.getName()).doesNotContain("1042");
            assertThat(span.getAttributes().asMap().values()).allSatisfy(value -> assertThat(String.valueOf(value)).doesNotContain("customers/1042"));
        });
    }

    /** A streamed answer is made on another thread, after the filter has returned. Its calls still count for its request. */
    @Test
    void aStreamedQuestionIsOneTaskWithItsModelCallsAndItsCostInside() {
        String stream = ask("/selfservice/stream", 1042, CUSTOMERS_QUESTION);

        assertThat(stream).contains("data:");
        List<SpanData> trace = spansOfOneTrace("task selfservice");
        SpanData task = trace.stream().filter(span -> span.getName().equals("task selfservice")).findFirst().orElseThrow();
        List<SpanData> modelCalls = trace.stream().filter(span -> span.getName().startsWith("chat ")).toList();
        assertThat(modelCalls).isNotEmpty().allSatisfy(call -> assertThat(under(call, task, trace)).isTrue());
        double sumOfCalls = modelCalls.stream().mapToDouble(call -> Double.parseDouble(attribute(call, "nimbus.cost.usd"))).sum();
        assertThat(Double.parseDouble(attribute(task, "nimbus.cost.usd"))).isPositive()
            .isCloseTo(sumOfCalls, org.assertj.core.data.Offset.offset(1e-12));
        assertThat(attribute(task, "outcome")).isEqualTo("answered");
    }

    /** What the tools returned for customer 1042: a bill's amount and one of its lines. */
    static final List<String> TOOL_RESULTS = List.of("1249.62", "588.82", "International roaming pack");

    /** No span holds the question, the answer, what a tool returned, or anything that opens a door. */
    static void nothingThatWasSaid(List<SpanData> trace, String question, String answer) {
        String sentence = JsonMapper.builder().build().readTree(answer).path("answer").asString();
        String probe = sentence.substring(0, Math.min(40, sentence.length()));
        assertThat(probe).as("a piece of the answer to look for").hasSizeGreaterThanOrEqualTo(20);
        for (SpanData span : trace) {
            for (Object value : span.getAttributes().asMap().values()) {
                String text = String.valueOf(value);
                assertThat(text).doesNotContain(question).doesNotContain(probe)
                    .doesNotContainIgnoringCase("bearer").doesNotContain("replay-mode-needs-no-key").doesNotContain("selfservice-local");
                assertThat(TOOL_RESULTS).noneSatisfy(result -> assertThat(text).contains(result));
            }
            assertThat(span.getEvents()).allSatisfy(event -> assertThat(event.getAttributes().asMap().values().toString())
                .doesNotContain(question).doesNotContain(probe));
        }
    }

    /** The bill summary is streamed by Reactor, on threads of its own. Its model call still counts for its request. */
    @Test
    void aSummaryStreamedByReactorIsOneTaskWithItsModelCallInside() {
        RestClient.create("http://localhost:" + this.port).get().uri("/customers/1042/bill-summary/stream").retrieve().body(String.class);

        List<SpanData> trace = spansOfOneTrace("task summary");
        SpanData task = trace.stream().filter(span -> span.getName().equals("task summary")).findFirst().orElseThrow();
        assertThat(trace.stream().filter(span -> span.getName().startsWith("chat ")).toList()).isNotEmpty()
            .allSatisfy(call -> assertThat(under(call, task, trace)).isTrue());
    }

    /** A question nobody recorded: the model call fails, and the error goes into the spans. The question must not. */
    @Test
    void aFailedModelCallPutsNothingThatWasSaidIntoTheTrace() {
        String question = "Why did my neighbour pay 77 rupees on the third of May?";
        try {
            ask("/assist", 1042, question);
        }
        catch (org.springframework.web.client.RestClientResponseException expected) {
            // The answer to the adviser is not what this test is about.
        }

        List<SpanData> trace = spansOfOneTrace("task assist");
        assertThat(trace).anySatisfy(span -> assertThat(span.getEvents()).isNotEmpty());
        assertThat(trace).allSatisfy(span -> {
            assertThat(span.getAttributes().asMap().values().toString()).doesNotContain("neighbour");
            assertThat(span.getEvents()).allSatisfy(event -> assertThat(event.getAttributes().asMap().values().toString())
                .doesNotContain("neighbour"));
            assertThat(span.getStatus().getDescription()).doesNotContain("neighbour");
        });
    }
}
