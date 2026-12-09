package mobile.nimbus.integration.letters;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** The route gives up on the agent, and the letter stays in the inbox. */
@DirtiesContext
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
    "camel.component.http.response-timeout=300", "nimbus.letters.when-failed=retry", "nimbus.letters.drafts=inline" })
class LeftInTheInboxTest {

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
    void theLetterIsReadAgainAndTheAgentAskedAgainAtEveryPoll() {
        GivingUp.slowAgent(AGENT);
        FOLDERS.drop("L-1", "Is my bill paid? Customer 1042.");

        Folders.waitFor(() -> AGENT.count("/internal/letters/draft") >= 3, Duration.ofSeconds(15));

        // Every read of the letter is a whole new exchange: the triage and the draft, both again.
        assertThat(AGENT.count("/internal/letters/triage")).isGreaterThanOrEqualTo(3);
        assertThat(FOLDERS.inboxIsEmpty()).isFalse();
        assertThat(FOLDERS.in("billing")).isEmpty();
    }
}
