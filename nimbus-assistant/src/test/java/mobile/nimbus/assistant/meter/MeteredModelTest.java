package mobile.nimbus.assistant.meter;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.observation.DefaultMeterObservationHandler;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import mobile.nimbus.assistant.loop.ModelWire;
import mobile.nimbus.assistant.loop.ModelWire.Reply;
import org.junit.jupiter.api.AfterEach;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.observation.ChatModelObservationContext;
import org.springframework.ai.chat.observation.DefaultChatModelObservationConvention;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.observation.conventions.AiProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The hand-written loop's model calls land in the same timer as Spring AI's own: one name, the
 * same keys. A provider is played by a small server that sends the body of a real recorded answer.
 */
class MeteredModelTest {

    /** A real answer of the provider to one self-service question, recorded in section 14. */
    static final Path RECORDED = Path.of("src/main/resources/replay/s14-26-0a2b9fa6ba27bdb7.json");

    HttpServer provider;

    int status = 200;

    MeterRegistry meters = new SimpleMeterRegistry();

    ObservationRegistry observations = ObservationRegistry.create();

    MeteredModel model;

    @BeforeEach
    void start() throws IOException {
        String body = JsonMapper.builder().build().readTree(Files.readString(RECORDED)).path("response").path("body").toString();
        this.provider = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        this.provider.createContext("/v1/responses", exchange -> {
            byte[] bytes = (this.status == 200 ? body : "{\"error\": {\"message\": \"slow down\"}}").getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(this.status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        this.provider.start();
        this.observations.observationConfig().observationHandler(new DefaultMeterObservationHandler(this.meters));
        var wire = new ModelWire("http://localhost:" + this.provider.getAddress().getPort() + "/v1", "test-key", "gpt-6-luna",
                Duration.ofSeconds(5));
        this.model = new MeteredModel(wire, this.observations);
    }

    @AfterEach
    void stop() {
        this.provider.stop(0);
    }

    @Test
    void aCallOfOurLoopIsTimedUnderSpringAisNameAndKeys() {
        Reply reply = this.model.call("Answer briefly.", List.of(ModelWire.userMessage("Is my newest bill paid?")), List.of(),
                Duration.ofSeconds(5));

        assertThat(reply.failed()).isFalse();
        Timer timer = this.meters.find("gen_ai.client.operation").timer();
        assertThat(timer).isNotNull();
        assertThat(timer.count()).isEqualTo(1);
        assertThat(timer.getId().getTag("gen_ai.operation.name")).isEqualTo("chat");
        assertThat(timer.getId().getTag("gen_ai.system")).isEqualTo("openai");
        assertThat(timer.getId().getTag("gen_ai.request.model")).isEqualTo("gpt-6-luna");
        assertThat(timer.getId().getTag("gen_ai.response.model")).isEqualTo("gpt-6-luna");
        assertThat(timer.getId().getTag("error")).isEqualTo("none");
    }

    /**
     * A call that Spring AI observes itself, and one of ours, in the same registry: one timer, not two.
     * If a later Spring AI adds a key to its convention, this fails: Micrometer's Prometheus registry
     * keeps one set of keys for a name, and would drop one of the two meters without a word.
     */
    @Test
    void springAisOwnCallAndOursAreOneSeries() {
        var context = ChatModelObservationContext.builder()
            .prompt(new Prompt("Is my newest bill paid?", ChatOptions.builder().model("gpt-6-luna").build()))
            .provider(AiProvider.OPENAI.value())
            .build();
        context.setResponse(new ChatResponse(List.of(), ChatResponseMetadata.builder().model("gpt-6-luna").build()));
        Observation.createNotStarted(new DefaultChatModelObservationConvention(), () -> context, this.observations).observe(() -> { });

        this.model.call("Answer briefly.", List.of(ModelWire.userMessage("Is my newest bill paid?")), List.of(), Duration.ofSeconds(5));

        assertThat(this.meters.find("gen_ai.client.operation").timers()).hasSize(1);
        assertThat(this.meters.find("gen_ai.client.operation").timer().count()).isEqualTo(2);
    }

    @Test
    void theProvidersOwnWordsAboutTheTokensAreKept() {
        Reply reply = this.model.call("Answer briefly.", List.of(ModelWire.userMessage("Is my newest bill paid?")), List.of(),
                Duration.ofSeconds(5));

        assertThat(reply.usage().inputTokens()).isEqualTo(1066);
        assertThat(reply.usage().details().path("input_tokens_details").path("cache_write_tokens").asInt()).isEqualTo(1063);
        assertThat(reply.usage().tier()).isEqualTo("default");
    }

    @Test
    void aCallThatTheProviderRefusedIsCountedAsAnError() {
        this.status = 429;

        Reply reply = this.model.call("Answer briefly.", List.of(ModelWire.userMessage("Is my newest bill paid?")), List.of(),
                Duration.ofSeconds(5));

        assertThat(reply.failed()).isTrue();
        Timer timer = this.meters.find("gen_ai.client.operation").timer();
        assertThat(timer.getId().getTag("error")).isEqualTo("ModelCallFailed");
        assertThat(timer.getId().getTag("gen_ai.response.model")).isEqualTo("none");
    }
}
