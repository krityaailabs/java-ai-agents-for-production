package mobile.nimbus.integration.letters;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * An agent's service that answers 503 is asked three times, by the route, with waits that grow: the
 * HTTP client does not send the request again by itself, or it would be six.
 */
@DirtiesContext
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = "nimbus.letters.drafts=inline")
class BusyAgentTest {

    static final StubAgent AGENT = StubAgent.start();

    static final Folders FOLDERS = new Folders();

    @DynamicPropertySource
    static void folders(DynamicPropertyRegistry properties) {
        properties.add("nimbus.letters.inbox", () -> FOLDERS.inbox().toString());
        properties.add("nimbus.letters.out", () -> FOLDERS.out().toString());
        properties.add("nimbus.letters.assistant", AGENT::address);
    }

    @AfterAll
    static void stop() {
        AGENT.close();
    }

    @Test
    void aBusyAgentIsAskedThreeTimesByTheRouteAndNeverByTheClient() throws Exception {
        AGENT.statuses.put("/internal/letters/triage", 503);
        FOLDERS.drop("L-busy", "No signal since Monday. Customer 1077.");

        long started = System.nanoTime();
        Folders.waitFor(() -> FOLDERS.inbox().resolve(".failed").resolve("L-busy.txt").toFile().exists(), Duration.ofSeconds(20));
        long tookMs = (System.nanoTime() - started) / 1_000_000;
        // Without the setting, the client would have sent each request again one second after its 503.
        Thread.sleep(1500);

        assertThat(AGENT.count("/internal/letters/triage")).isEqualTo(3);
        // Two waits, of about one second and about two, spread at random.
        assertThat(tookMs).isGreaterThan(1500);
    }
}
