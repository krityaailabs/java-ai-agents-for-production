package mobile.nimbus.assistant.meter;

import java.math.BigDecimal;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import com.openai.models.responses.ResponseUsage;
import io.micrometer.context.ContextExecutorService;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import io.micrometer.observation.contextpropagation.ObservationThreadLocalAccessor;
import mobile.nimbus.assistant.loop.ModelWire.Reply;
import mobile.nimbus.assistant.loop.ModelWire.Usage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.metadata.DefaultUsage;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

/** The filter prices a call, the handler counts it under the feature of the task above it. */
class ModelMeterTest {

    MeterRegistry meters = new SimpleMeterRegistry();

    ObservationRegistry observations = ObservationRegistry.create();

    // Both are held for the whole JVM. A Spring context of another test may have set them: they are put back.
    final ObservationRegistry tasksBefore = Tasks.registry();

    final ObservationRegistry accessorBefore = ObservationThreadLocalAccessor.getInstance().getObservationRegistry();

    {
        this.observations.observationConfig()
            .observationFilter(new CostFilter(PriceListTest.PRICES))
            .observationHandler(new ModelMeter(this.meters))
            .observationHandler(new TaskMeter(this.meters));
        Tasks.use(this.observations);
        // What Spring Boot does at start: the accessor that carries an observation to another thread uses this registry.
        ObservationThreadLocalAccessor.getInstance().setObservationRegistry(this.observations);
    }

    @AfterEach
    void putBack() {
        Tasks.use(this.tasksBefore);
        ObservationThreadLocalAccessor.getInstance().setObservationRegistry(this.accessorBefore);
    }

    /** A model call of the hand-written loop that came back with this usage. */
    void call(String usageJson) {
        var call = new ModelCall("gpt-6-luna");
        call.reply(new Reply(200, List.of(), new Usage(0, 0, JsonMapper.builder().build().readTree(usageJson), "gpt-6-luna",
                "default"), null));
        Observation.createNotStarted("gen_ai.client.operation", () -> call, this.observations).observe(() -> {
        });
    }

    static final String CALL = """
            {"input_tokens": 1000, "input_tokens_details": {"cached_tokens": 600, "cache_write_tokens": 300,
             "cache_write_tokens_details": {"ttl_30m_tokens": 300, "ttl_12h_tokens": 0}},
             "output_tokens": 100, "output_tokens_details": {"reasoning_tokens": 40}}""";

    // 100 x 0.10 + 600 x 0.01 + 300 x 0.125 + 100 x 0.50 = 10 + 6 + 37.5 + 50 = 103.5 per million
    static final double ONE_CALL = 0.0001035;

    double tokens(String feature, String kind) {
        var counter = this.meters.find("nimbus.model.tokens").tags("feature", feature, "kind", kind).counter();
        return counter == null ? 0 : counter.count();
    }

    @Test
    void aCallIsCountedByKindOfTokenAndPricedUnderItsTask() {
        var task = new Task("selfservice", true);
        Observation.createNotStarted(new Task.Convention(), () -> task, this.observations).observe(() -> {
            call(CALL);
            call(CALL);
            Tasks.ended("ANSWERED");
        });

        assertThat(tokens("selfservice", "input")).isEqualTo(200);
        assertThat(tokens("selfservice", "cached")).isEqualTo(1200);
        assertThat(tokens("selfservice", "cache_write")).isEqualTo(600);
        assertThat(tokens("selfservice", "output")).isEqualTo(120);
        assertThat(tokens("selfservice", "reasoning")).isEqualTo(80);
        assertThat(this.meters.find("nimbus.model.cost").tag("feature", "selfservice").counter().count())
            .isCloseTo(2 * ONE_CALL, org.assertj.core.data.Offset.offset(1e-12));
        assertThat(task.dollars()).isEqualByComparingTo(new BigDecimal("0.000207"));
        var summary = this.meters.find("nimbus.task.cost").tags("feature", "selfservice", "outcome", "answered", "priced", "yes").summary();
        assertThat(summary.count()).isEqualTo(1);
        assertThat(summary.totalAmount()).isCloseTo(2 * ONE_CALL * 1_000_000, org.assertj.core.data.Offset.offset(1e-6));
        // 207 millionths: above the bucket of 200, inside the bucket of 500.
        var buckets = summary.takeSnapshot().histogramCounts();
        assertThat(java.util.Arrays.stream(buckets).filter(b -> b.bucket() == 200).findFirst().orElseThrow().count()).isZero();
        assertThat(java.util.Arrays.stream(buckets).filter(b -> b.bucket() == 500).findFirst().orElseThrow().count()).isEqualTo(1);
    }

    @Test
    void aCallOutsideAnyTaskStillCounts() {
        call(CALL);

        assertThat(tokens("none", "input")).isEqualTo(100);
    }

    @Test
    void aCallOnAnotherThreadCountsForTheTaskWhenTheThreadCarriesIt() throws Exception {
        var task = new Task("selfservice");
        ExecutorService carried = ContextExecutorService.wrap(Executors.newVirtualThreadPerTaskExecutor());
        ExecutorService plain = Executors.newVirtualThreadPerTaskExecutor();
        Observation.createNotStarted(new Task.Convention(), () -> task, this.observations).observe(() -> {
            try {
                carried.submit(() -> call(CALL)).get();
                plain.submit(() -> call(CALL)).get();
            }
            catch (Exception failed) {
                throw new IllegalStateException(failed);
            }
        });

        assertThat(task.sum().calls()).isEqualTo(1);
        assertThat(tokens("selfservice", "input")).isEqualTo(100);
        assertThat(tokens("none", "input")).isEqualTo(100);
    }

    @Test
    void aModelThatIsNotInThePriceListIsCountedApartAndNotAsFree() {
        var call = new ModelCall("gpt-6-terra");
        call.reply(new Reply(200, List.of(), new Usage(0, 0, JsonMapper.builder().build().readTree(CALL), "gpt-6-terra",
                "default"), null));
        var task = new Task("assist");
        Observation.createNotStarted(new Task.Convention(), () -> task, this.observations)
            .observe(() -> Observation.createNotStarted("gen_ai.client.operation", () -> call, this.observations).observe(() -> {
            }));

        assertThat(this.meters.find("nimbus.model.unpriced").tag("model", "gpt-6-terra").counter().count()).isEqualTo(1);
        assertThat(this.meters.find("nimbus.model.cost").counter()).isNull();
        assertThat(task.sum().unpriced()).isEqualTo(1);
    }

    @Test
    void springAisUsageGivesTheSameKindsThroughTheProvidersOwnObject() {
        ResponseUsage provider = ResponseUsage.builder()
            .inputTokens(1000)
            .inputTokensDetails(ResponseUsage.InputTokensDetails.builder()
                .cachedTokens(600)
                .cacheWriteTokens(300)
                .cacheWriteTokensDetails(ResponseUsage.InputTokensDetails.CacheWriteTokensDetails.builder()
                    .ttl30mTokens(200)
                    .ttl12hTokens(100)
                    .build())
                .build())
            .outputTokens(100)
            .outputTokensDetails(ResponseUsage.OutputTokensDetails.builder().reasoningTokens(40).build())
            .totalTokens(1100)
            .build();
        var usage = new DefaultUsage(1000, 100, 1100, provider, 600L, 300L);

        assertThat(TokenUse.of(usage)).isEqualTo(new TokenUse(1000, 600, 200, 100, 100, 40));
    }

    @Test
    void aCallOfSpringAisChatModelIsPricedByTheSameKindsAsOurs() {
        ResponseUsage provider = ResponseUsage.builder()
            .inputTokens(1000)
            .inputTokensDetails(ResponseUsage.InputTokensDetails.builder()
                .cachedTokens(600)
                .cacheWriteTokens(300)
                .cacheWriteTokensDetails(ResponseUsage.InputTokensDetails.CacheWriteTokensDetails.builder()
                    .ttl30mTokens(200)
                    .ttl12hTokens(100)
                    .build())
                .build())
            .outputTokens(100)
            .outputTokensDetails(ResponseUsage.OutputTokensDetails.builder().reasoningTokens(40).build())
            .totalTokens(1100)
            .build();
        var context = org.springframework.ai.chat.observation.ChatModelObservationContext.builder()
            .prompt(new org.springframework.ai.chat.prompt.Prompt("Is my newest bill paid?",
                    org.springframework.ai.chat.prompt.ChatOptions.builder().model("gpt-6-luna").build()))
            .provider("openai")
            .build();
        context.setResponse(new org.springframework.ai.chat.model.ChatResponse(List.of(),
                org.springframework.ai.chat.metadata.ChatResponseMetadata.builder()
                    .model("gpt-6-luna")
                    .usage(new DefaultUsage(1000, 100, 1100, provider, 600L, 300L))
                    .build()));
        Observation.createNotStarted("gen_ai.client.operation", () -> context, this.observations).observe(() -> {
        });

        // 100 x 0.10 + 600 x 0.01 + 200 x 0.125 + 100 x 0.25 + 100 x 0.50 = 10 + 6 + 25 + 25 + 50 = 116 per million
        assertThat(tokens("none", "input")).isEqualTo(100);
        assertThat(tokens("none", "cached")).isEqualTo(600);
        assertThat(tokens("none", "cache_write")).isEqualTo(300);
        assertThat(tokens("none", "output")).isEqualTo(60);
        assertThat(tokens("none", "reasoning")).isEqualTo(40);
        assertThat(this.meters.find("nimbus.model.cost").tags("feature", "none", "model", "gpt-6-luna").counter().count())
            .isCloseTo(0.000116, org.assertj.core.data.Offset.offset(1e-12));
    }

    @Test
    void anEmbeddingCallIsPricedAsInputOfItsOwnModel() {
        var context = org.springframework.ai.embedding.observation.EmbeddingModelObservationContext.builder()
            .embeddingRequest(new org.springframework.ai.embedding.EmbeddingRequest(List.of("How much is the late payment fee?"), null))
            .provider("openai")
            .build();
        context.setResponse(new org.springframework.ai.embedding.EmbeddingResponse(List.of(),
                new org.springframework.ai.embedding.EmbeddingResponseMetadata("text-embedding-3-small", new DefaultUsage(5000, 0))));
        Observation.createNotStarted("gen_ai.client.operation", () -> context, this.observations).observe(() -> {
        });

        // 5,000 x 0.02 per million
        assertThat(tokens("none", "input")).isEqualTo(5000);
        assertThat(this.meters.find("nimbus.model.cost").tags("feature", "none", "model", "text-embedding-3-small").counter().count())
            .isCloseTo(0.0001, org.assertj.core.data.Offset.offset(1e-12));
    }

    @Test
    void theModelWireAnswersAreReadTheSameWay() {
        var reply = new Reply(200, List.of(), new Usage(0, 0, JsonMapper.builder().build().readTree(CALL), "gpt-6-luna", "default"),
                null);
        assertThat(TokenUse.of(reply.usage().details())).isEqualTo(new TokenUse(1000, 600, 300, 0, 100, 40));
    }

    @Test
    void aCallThatEndedWithoutAnyCountIsCountedOnItsOwnUnderItsFeature() {
        Observation.createNotStarted(new Task.Convention(), () -> new Task("selfservice", true), this.observations).observe(() -> {
            var call = new ModelCall("gpt-6-luna");
            call.reply(new Reply(503, List.of(), new Usage(0, 0, null, null, null), "busy"));
            Observation.createNotStarted("gen_ai.client.operation", () -> call, this.observations).observe(() -> {
            });
        });

        assertThat(this.meters.find("nimbus.model.uncounted").tag("feature", "selfservice").counter().count()).isEqualTo(1);
        assertThat(this.meters.find("nimbus.model.cost").counter()).isNull();
    }

    @Test
    void workThatIsTakenOverIsMarkedSoThatItsCostCanBeReadApart() {
        Tasks.asTask("credits", () -> {
            call(CALL);
            return "done";
        });

        assertThat(this.meters.find("nimbus.task.cost").tags("feature", "credits", "execution", "again").summary().count()).isEqualTo(1);
    }
}
