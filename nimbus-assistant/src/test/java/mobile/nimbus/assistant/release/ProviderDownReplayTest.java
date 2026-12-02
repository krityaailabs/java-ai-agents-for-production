package mobile.nimbus.assistant.release;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.MeterRegistry;
import mobile.nimbus.assistant.policy.PolicyIndex;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The policy channel with the provider down, end to end: the pieces are in PostgreSQL, the model
 * calls are recordings. Between this service and the replay server stands a switch: while it is
 * up, it passes every call on; while it is down, it answers 503, as a provider does when it is
 * broken. The local model is reached through the replay server directly, as in a lab.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = { "nimbus.replay.port=18240", "spring.ai.openai.base-url=http://localhost:18241/v1",
                "nimbus.policies.store=pgvector", "nimbus.policies.search=hybrid" })
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ProviderDownReplayTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer(
            DockerImageName.parse("pgvector/pgvector:0.8.1-pg17").asCompatibleSubstituteFor("postgres"));

    static final AtomicBoolean down = new AtomicBoolean();

    static final AtomicInteger refused = new AtomicInteger();

    static HttpServer theSwitch;

    @BeforeAll
    static void switchInFrontOfTheReplayServer() throws IOException {
        var client = HttpClient.newHttpClient();
        theSwitch = HttpServer.create(new InetSocketAddress("localhost", 18241), 0);
        theSwitch.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        theSwitch.createContext("/", exchange -> {
            try (exchange) {
                byte[] body = exchange.getRequestBody().readAllBytes();
                if (down.get()) {
                    refused.incrementAndGet();
                    byte[] error = "{\"error\": {\"message\": \"The provider is down.\", \"type\": \"server_error\"}}"
                        .getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Content-Type", "application/json");
                    exchange.sendResponseHeaders(503, error.length);
                    exchange.getResponseBody().write(error);
                    return;
                }
                var forward = HttpRequest.newBuilder(URI.create("http://localhost:18240" + exchange.getRequestURI()))
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer replay-mode-needs-no-key")
                    .POST(HttpRequest.BodyPublishers.ofByteArray(body))
                    .build();
                HttpResponse<byte[]> answer = client.send(forward, HttpResponse.BodyHandlers.ofByteArray());
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(answer.statusCode(), answer.body().length);
                exchange.getResponseBody().write(answer.body());
            }
            catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        });
        theSwitch.start();
    }

    @AfterAll
    static void switchOff() {
        theSwitch.stop(0);
    }

    @Autowired
    PolicyIndex index;

    @Autowired
    Provider provider;

    @Autowired
    MeterRegistry meters;

    @LocalServerPort
    int port;

    @BeforeAll
    void piecesInTheStore() {
        down.set(false);
        this.index.ingest();
    }

    @BeforeEach
    void providerDownAgain() {
        down.set(true);
        refused.set(0);
        this.provider.forget();
    }

    HttpResponse<String> ask(String path, String question) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + this.port + path))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString("{\"question\": \"" + question + "\"}"))
            .build();
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    @Test
    void aCustomerIsToldToTryAgainLaterNotShownAServerError() throws Exception {
        var reply = ask("/policy/ask", "How much is the late payment fee?");
        assertThat(reply.statusCode()).isEqualTo(503);
        assertThat(reply.headers().firstValue("Retry-After")).hasValue("30");
        assertThat(reply.body()).contains(ProviderDown.SORRY).contains("\"found\" : false");
    }

    @Test
    void aQuestionThatTheSearchByWordsCannotFindIsNotAnsweredWithWeHaveNoRule() throws Exception {
        // No word of it is in any document. With the provider up, the search by meaning would still look.
        var reply = ask("/policy/ask", "Zxqvly wplkum?");
        assertThat(reply.statusCode()).isEqualTo(503);
        assertThat(reply.body()).contains(ProviderDown.SORRY);
    }

    @Test
    void anAdviserGetsTheLocalModelsAnswerWithANoteThatSaysSo() throws Exception {
        var reply = ask("/internal/policy/ask", "How much is the late payment fee?");
        assertThat(reply.statusCode()).isEqualTo(200);
        assertThat(reply.headers().firstValue("X-Nimbus-Model")).hasValue("fallback");
        assertThat(reply.body()).contains("₹100").contains(AnswerCounts.FROM_THE_BACKUP);
        assertThat(this.meters.counter("nimbus.fallback.calls", "outcome", "ok").count()).isPositive();
    }

    @Test
    void afterOneFailureTheProviderIsLeftAloneAndNoQuestionWaitsForIt() throws Exception {
        assertThat(ask("/internal/policy/ask", "How much is the late payment fee?").statusCode()).isEqualTo(200);
        assertThat(this.provider.skipped()).isTrue();
        int before = refused.get();
        assertThat(ask("/internal/policy/ask", "How much is the late payment fee?").statusCode()).isEqualTo(200);
        // Neither the question's embedding nor the answer was asked of the provider the second time.
        assertThat(refused.get()).isEqualTo(before);
    }

    @Test
    void aCustomerAskingWhileTheProviderIsLeftAloneIsAnsweredAtOnce() throws Exception {
        assertThat(ask("/internal/policy/ask", "How much is the late payment fee?").statusCode()).isEqualTo(200);
        int before = refused.get();
        var reply = ask("/policy/ask", "How much is the late payment fee?");
        assertThat(reply.statusCode()).isEqualTo(503);
        assertThat(Integer.parseInt(reply.headers().firstValue("Retry-After").orElseThrow())).isBetween(1, 30);
        assertThat(reply.body()).contains(ProviderDown.SORRY);
        assertThat(refused.get()).isEqualTo(before);
    }
}
