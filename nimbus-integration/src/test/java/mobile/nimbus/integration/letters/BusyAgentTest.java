package mobile.nimbus.integration.letters;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** An agent's service that answers 503 is asked once: the HTTP client does not send the request again by itself. */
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
    void aBusyAgentIsAskedOnce() throws Exception {
        AGENT.statuses.put("/internal/letters/triage", 503);
        FOLDERS.drop("L-busy", "No signal since Monday. Customer 1077.");

        Folders.waitFor(FOLDERS::inboxIsEmpty, Duration.ofSeconds(10));
        // Without the setting, the client would have sent the request again one second after the 503.
        Thread.sleep(1500);

        assertThat(AGENT.count("/internal/letters/triage")).isEqualTo(1);
    }
}
