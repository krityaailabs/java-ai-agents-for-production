package mobile.nimbus.integration.letters;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * The agent's service cannot be reached: after three letters that could not reach it, the route
 * stops reading the inbox, and the other letters wait there instead of going to .failed.
 */
@DirtiesContext
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = { "nimbus.letters.drafts=inline",
    "nimbus.letters.assistant=localhost:1", "nimbus.letters.redeliveries=0", "nimbus.letters.stop-reading-after=3",
    "nimbus.letters.stop-reading-for=60s" })
class StopReadingTest {

    static final Folders FOLDERS = new Folders();

    @DynamicPropertySource
    static void folders(DynamicPropertyRegistry properties) {
        properties.add("nimbus.letters.inbox", () -> FOLDERS.inbox().toString());
        properties.add("nimbus.letters.out", () -> FOLDERS.out().toString());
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
    void afterThreeLettersThatCouldNotReachTheAgentTheOthersWaitInTheInbox() throws Exception {
        for (int i = 1; i <= 8; i++) {
            FOLDERS.drop("L-s" + i, "No signal since Monday.");
        }

        Folders.waitFor(() -> failed() == 3, Duration.ofSeconds(20));
        Thread.sleep(3000);

        assertThat(failed()).isEqualTo(3);
        assertThat(waiting()).isEqualTo(5);
    }
}
