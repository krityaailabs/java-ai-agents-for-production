package mobile.nimbus.integration.letters;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.time.Duration;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** The route gives up on the agent, and the letter is moved aside for a person. */
@DirtiesContext
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
    "camel.component.http.response-timeout=300", "nimbus.letters.when-failed=move", "nimbus.letters.drafts=inline" })
class MovedAsideTest {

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
    void theLetterGoesToTheFailedFolderAfterOneTry() throws Exception {
        GivingUp.slowAgent(AGENT);
        FOLDERS.drop("L-1", "Is my bill paid? Customer 1042.");

        Folders.waitFor(() -> Files.exists(FOLDERS.inbox().resolve(".failed/L-1.txt")), Duration.ofSeconds(10));
        Thread.sleep(1500);

        assertThat(AGENT.count("/internal/letters/draft")).isEqualTo(1);
        assertThat(FOLDERS.inboxIsEmpty()).isTrue();
    }
}
