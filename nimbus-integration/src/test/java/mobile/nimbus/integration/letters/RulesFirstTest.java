package mobile.nimbus.integration.letters;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** The rules sort what they are sure of, and only the rest costs a model call. */
@DirtiesContext
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = { "nimbus.letters.sorter=rules-first",
    "nimbus.letters.drafts=inline" })
class RulesFirstTest {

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
    void aLetterTheRulesAreSureOfNeverReachesTheAgent() {
        AGENT.answers.put("/internal/letters/triage", """
                {"letterId":"L-b","team":"network","customerId":null,"billId":null,"question":"","dropped":[]}""");
        FOLDERS.drop("L-a", "No signal at home since Monday.");
        FOLDERS.drop("L-b", "My bill is fine, the problem is the signal.");

        Folders.waitFor(() -> FOLDERS.in("network").size() == 2, Duration.ofSeconds(10));

        assertThat(AGENT.calls).hasSize(1);
        assertThat(AGENT.calls.getFirst().body()).contains("\"letterId\":\"L-b\"");
    }
}
