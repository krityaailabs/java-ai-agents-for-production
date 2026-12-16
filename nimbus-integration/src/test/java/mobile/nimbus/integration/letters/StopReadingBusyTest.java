package mobile.nimbus.integration.letters;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.time.Duration;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * The agent's service answers 503 to every letter: after three of them, the route stops reading the
 * inbox, as it does when the service cannot be reached, and the other letters wait there.
 */
@DirtiesContext
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = { "nimbus.letters.drafts=inline",
    "nimbus.letters.redeliveries=0", "nimbus.letters.stop-reading-after=3",
    "nimbus.letters.stop-reading-for=60s" })
class StopReadingBusyTest {

    static final Folders FOLDERS = new Folders();

    static final StubAgent AGENT = StubAgent.start();

    @AfterAll
    static void stop() {
        AGENT.close();
    }

    @DynamicPropertySource
    static void folders(DynamicPropertyRegistry properties) {
        properties.add("nimbus.letters.inbox", () -> FOLDERS.inbox().toString());
        properties.add("nimbus.letters.out", () -> FOLDERS.out().toString());
        properties.add("nimbus.letters.assistant", AGENT::address);
    }

    int failed() {
        File[] files = FOLDERS.inbox().resolve(".failed").toFile().listFiles();
        return files == null ? 0 : files.length;
    }

    int waiting() {
        File[] files = FOLDERS.inbox().toFile().listFiles(f -> f.getName().endsWith(".txt"));
        return files == null ? 0 : files.length;
    }

    @Test
    void afterThreeLettersThatTheBusyAgentRefusedTheOthersWaitInTheInbox() throws Exception {
        AGENT.statuses.put("/internal/letters/triage", 503);
        for (int i = 1; i <= 8; i++) {
            FOLDERS.drop("L-s" + i, "No signal since Monday.");
        }

        Folders.waitFor(() -> failed() == 3, Duration.ofSeconds(20));
        Thread.sleep(3000);

        assertThat(failed()).isEqualTo(3);
        assertThat(waiting()).isEqualTo(5);
    }
}
