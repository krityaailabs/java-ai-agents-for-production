package mobile.nimbus.assistant.meter;

import static org.assertj.core.api.Assertions.assertThat;

import dev.langchain4j.model.openai.OpenAiResponsesChatModel;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.observation.DefaultMeterObservationHandler;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * A call that LangChain4j makes, with its own model and its own HTTP client, lands on the same
 * timer as every other model call, priced, under the task that made it. The provider is the small
 * server that sends the body of a real recorded answer.
 */
class LangChainCallsTest extends ProviderStandIn {

    MeterRegistry meters = new SimpleMeterRegistry();

    ObservationRegistry observations = ObservationRegistry.create();

    final ObservationRegistry tasksBefore = Tasks.registry();

    {
        this.observations.observationConfig()
            .observationFilter(new CostFilter(PriceListTest.PRICES))
            .observationHandler(new ModelMeter(this.meters))
            .observationHandler(new DefaultMeterObservationHandler(this.meters));
        Tasks.use(this.observations);
    }

    @AfterEach
    void putBack() {
        Tasks.use(this.tasksBefore);
    }

    @Test
    void aCallOfLangChain4jIsTimedUnderTheSameNameAndPricedUnderItsTask() {
        var model = OpenAiResponsesChatModel.builder()
            .baseUrl("http://localhost:" + this.provider.getAddress().getPort() + "/v1")
            .apiKey("test-key")
            .modelName("gpt-6-luna")
            .reasoningEffort("low")
            .store(false)
            .listeners(new LangChainCalls(this.observations))
            .build();

        var task = new Task("team", false);
        Observation.createNotStarted(new Task.Convention(), () -> task, this.observations)
            .observe(() -> model.chat("Is my newest bill paid?"));

        Timer timer = this.meters.find("gen_ai.client.operation").timer();
        assertThat(timer.count()).isEqualTo(1);
        assertThat(timer.getId().getTag("gen_ai.operation.name")).isEqualTo("chat");
        assertThat(timer.getId().getTag("gen_ai.system")).isEqualTo("openai");
        assertThat(timer.getId().getTag("gen_ai.request.model")).isEqualTo("gpt-6-luna");
        assertThat(timer.getId().getTag("gen_ai.response.model")).isEqualTo("gpt-6-luna");
        // The recorded answer wrote 1,063 of its 1,066 input tokens to the provider's cache.
        assertThat(this.meters.find("nimbus.model.tokens").tags("feature", "team", "kind", "cache_write").counter().count())
            .isEqualTo(1063);
        assertThat(this.meters.find("nimbus.model.cost").tag("feature", "team").counter().count()).isPositive();
        assertThat(task.dollars()).isPositive();
    }
}
