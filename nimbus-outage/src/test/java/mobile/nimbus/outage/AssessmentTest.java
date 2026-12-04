package mobile.nimbus.outage;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** The worker with an assistant of the test's own, which answers each tower as the test says. */
@SpringBootTest(properties = "nimbus.outage.assessments-at-once=2")
class AssessmentTest extends WithBrokerAndDatabase {

    static final List<String> ASKED = new CopyOnWriteArrayList<>();

    static final AtomicInteger OPEN_NOW = new AtomicInteger();

    static final AtomicInteger MOST_AT_ONCE = new AtomicInteger();

    static final HttpServer ASSISTANT = start();

    static HttpServer start() {
        try {
            var server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
            server.createContext("/internal/outage/assess", exchange -> {
                String asked = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                ASKED.add(asked);
                MOST_AT_ONCE.accumulateAndGet(OPEN_NOW.incrementAndGet(), Math::max);
                try {
                    Thread.sleep(300);
                }
                catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
                OPEN_NOW.decrementAndGet();
                String answer = asked.contains("T-8001")
                        ? "{\"kind\":\"FAULT\",\"towers\":[\"T-8001\"],\"areas\":[\"Harbour district\"],\"etaMinutes\":180,"
                                + "\"plannedUntil\":null,\"doubts\":[],\"stop\":\"ANSWERED\",\"modelCalls\":2}"
                        : asked.contains("T-8002")
                                ? "{\"kind\":\"PLANNED_WORK\",\"towers\":[\"T-8002\"],\"areas\":[\"Mill Road\"],\"etaMinutes\":null,"
                                        + "\"plannedUntil\":\"2026-11-12T11:00:00Z\",\"doubts\":[],\"stop\":\"ANSWERED\",\"modelCalls\":2}"
                                : null;
                byte[] body = answer == null ? new byte[0] : answer.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(answer == null ? 503 : 200, answer == null ? -1 : body.length);
                exchange.getResponseBody().write(body);
                exchange.close();
            });
            server.start();
            return server;
        }
        catch (IOException failed) {
            throw new UncheckedIOException(failed);
        }
    }

    @DynamicPropertySource
    static void ourAssistant(DynamicPropertyRegistry registry) {
        registry.add("nimbus.outage.assistant-url", () -> "http://localhost:" + ASSISTANT.getAddress().getPort());
    }

    @AfterAll
    static void stop() {
        ASSISTANT.stop(0);
    }

    @Autowired
    LineEvents events;

    @BeforeEach
    void forget() {
        ASKED.clear();
        MOST_AT_ONCE.set(0);
    }

    private void down(String tower, int lines) {
        for (int n = 1; n <= lines; n++) {
            this.events.handle(new LineEvent(tower + "-" + n, "+9155580%05d".formatted(n + Math.abs(tower.hashCode() % 900) * 100),
                    tower, "DOWN", 1, Instant.parse("2026-11-12T09:14:00Z").plusMillis(n)));
        }
    }

    private List<String> texts(String like) {
        return this.jdbc.sql("SELECT DISTINCT body FROM outage.sms_out WHERE body LIKE ?").param(like).query(String.class).list();
    }

    @Test
    void oneIncidentIsOneAssessmentAndItsCustomersGetTheEstimate() {
        down("T-8001", 50);

        await(() -> count("SELECT count(*) FROM outage.sms_out WHERE body LIKE '%Harbour district%'") == 50);
        assertThat(ASKED).singleElement().asString().contains("\"tower\":\"T-8001\"").contains("\"lines\":50")
            .contains("\"from\":\"2026-11-12T09:14:00.001Z\"").contains("\"to\":\"2026-11-12T09:14:00.050Z\"");
        assertThat(texts("%Harbour district%")).containsExactly(Notices.FAULT_WITH_ESTIMATE.formatted("Harbour district", "3 hours"));
    }

    @Test
    void plannedWorkSaysUntilWhen() {
        down("T-8002", 5);

        await(() -> !texts("%Mill Road%").isEmpty());
        assertThat(texts("%Mill Road%")).containsExactly(Notices.PLANNED.formatted("Mill Road", "11:00"));
    }

    @Test
    void withoutAnAssessmentTheCustomersAreStillToldWhatTheFeedKnows() {
        down("T-8003", 3);

        await(() -> count("SELECT count(*) FROM outage.sms_out WHERE body = ?", LineEvents.DOWN_TEXT.formatted("T-8003")) == 3);
        assertThat(count("SELECT count(*) FROM outage.incident WHERE tower = 'T-8003' AND kind IS NULL")).isEqualTo(1);
    }

    @Test
    void sixIncidentsAtOnceAreNeverMoreThanTwoAssessmentsAtOnce() {
        for (int tower = 8101; tower <= 8106; tower++) {
            down("T-" + tower, 2);
        }

        await(() -> count("SELECT count(*) FROM outage.incident WHERE tower LIKE 'T-81%' AND state = 'NOTIFIED'") == 6);
        assertThat(ASKED).hasSize(6);
        assertThat(MOST_AT_ONCE.get()).isEqualTo(2);
    }
}
