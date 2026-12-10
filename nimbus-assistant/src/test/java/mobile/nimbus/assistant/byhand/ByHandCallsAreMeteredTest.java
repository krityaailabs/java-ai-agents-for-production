package mobile.nimbus.assistant.byhand;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.observation.DefaultMeterObservationHandler;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.observation.ObservationRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/**
 * Section two's clients call the provider by hand, through no framework and no loop. Their calls are
 * in the same timer as every other call to the model: a fourth road, and not an invisible one.
 */
class ByHandCallsAreMeteredTest {

    /** A real answer of the provider, recorded in section 14. */
    static final Path RECORDED = Path.of("src/main/resources/replay/s14-26-0a2b9fa6ba27bdb7.json");

    HttpServer provider;

    int status = 200;

    final MeterRegistry meters = new SimpleMeterRegistry();

    final ObservationRegistry observations = ObservationRegistry.create();

    String url;

    @BeforeEach
    void start() throws IOException {
        this.observations.observationConfig().observationHandler(new DefaultMeterObservationHandler(this.meters));
        String body = JsonMapper.builder().build().readTree(Files.readString(RECORDED)).path("response").path("body").toString();
        this.provider = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        this.provider.createContext("/v1/responses", exchange -> {
            exchange.getRequestBody().readAllBytes();
            byte[] bytes = (this.status == 200 ? body : "{\"error\": {\"message\": \"slow down\"}}").getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(this.status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        this.provider.start();
        this.url = "http://localhost:" + this.provider.getAddress().getPort() + "/v1";
    }

    @AfterEach
    void stop() {
        this.provider.stop(0);
    }

    long calls(String error) {
        var timer = this.meters.find("gen_ai.client.operation")
            .tags("gen_ai.operation.name", "chat", "gen_ai.request.model", "gpt-6-luna", "error", error)
            .timer();
        return timer == null ? 0 : timer.count();
    }

    @Test
    void theClientWithRecordsIsOnTheTimerOfEveryModelCall() {
        var client = new JdkModelClient(this.url, "test-key", "gpt-6-luna", this.observations);

        Reply reply = client.ask("Answer briefly.", "Is my newest bill paid?");

        assertThat(reply).isInstanceOf(Reply.Answer.class);
        assertThat(calls("none")).isEqualTo(1);
    }

    @Test
    void theCallWithNothingButTheJdkIsOnItToo() throws Exception {
        var raw = new RawModelCall(this.url, "test-key", "gpt-6-luna", this.observations);

        assertThat(raw.send("Answer briefly.", "Is my newest bill paid?").statusCode()).isEqualTo(200);
        assertThat(calls("none")).isEqualTo(1);
    }

    @Test
    void aCallThatTheProviderRefusesIsCountedAsAFailedOne() {
        this.status = 429;
        var client = new JdkModelClient(this.url, "test-key", "gpt-6-luna", this.observations);

        assertThat(client.ask("Answer briefly.", "Is my newest bill paid?")).isInstanceOf(Reply.Failed.class);
        assertThat(calls("none")).isZero();
        assertThat(calls("ModelCallFailed")).isEqualTo(1);
    }
}
