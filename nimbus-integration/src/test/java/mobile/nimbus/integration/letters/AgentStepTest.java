package mobile.nimbus.integration.letters;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** The route with the agent as its sorter, against a stand-in for the agent's service. */
@DirtiesContext
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = "nimbus.letters.drafts=inline")
class AgentStepTest {

    static final StubAgent AGENT = StubAgent.start();

    static final Folders FOLDERS = new Folders();

    @DynamicPropertySource
    static void folders(DynamicPropertyRegistry properties) {
        properties.add("nimbus.letters.inbox", () -> FOLDERS.inbox().toString());
        properties.add("nimbus.letters.out", () -> FOLDERS.out().toString());
        properties.add("nimbus.letters.assistant", AGENT::address);
        properties.add("nimbus.letters.sorter", () -> "agent");
    }

    @AfterAll
    static void stop() {
        AGENT.close();
    }

    @Test
    void theAgentsTeamDecidesTheFolderAndTheLetterIsCopiedUnchanged() {
        AGENT.answers.put("/internal/letters/triage", """
                {"letterId":"L-7","team":"porting","customerId":1210,"billId":null,"question":"","dropped":[]}""");
        FOLDERS.drop("L-7", "Will I get a final bill before you release my number? Customer 1210.");

        // The route writes ".writing-L-7.txt" first and then renames it: wait for the letter's own name (final pass, 2026-12-12).
        Folders.waitFor(() -> FOLDERS.in("porting").contains("L-7.txt"), Duration.ofSeconds(10));

        assertThat(FOLDERS.in("porting")).containsExactly("L-7.txt");
        // The rules would have said billing: the letter has the word "bill".
        assertThat(FOLDERS.in("billing")).isEmpty();
        var asked = AGENT.calls.stream().filter(c -> c.body().contains("\"letterId\":\"L-7\"")).toList();
        assertThat(asked).hasSize(1);
        assertThat(asked.getFirst().body()).contains("final bill");
    }

    @Test
    void aTeamThatIsNotOneOfOursFailsTheLetterAndMakesNoFolder() {
        AGENT.answers.put("/internal/letters/triage", """
                {"letterId":"L-8","team":"../x","customerId":null,"billId":null,"question":"","dropped":[]}""");
        FOLDERS.drop("L-8", "My phone has no signal.");

        Folders.waitFor(() -> FOLDERS.inbox().resolve(".failed").resolve("L-8.txt").toFile().exists(), Duration.ofSeconds(10));

        assertThat(FOLDERS.out().resolve("x")).doesNotExist();
        assertThat(FOLDERS.out().getParent().resolve("x")).doesNotExist();
    }
}
