package mobile.nimbus.integration.letters;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Lab, section 20. Copy this file to
 * nimbus-integration/src/test/java/mobile/nimbus/integration/letters/ and run
 *   ./mvnw -q -pl nimbus-integration test -Dtest=LabFallbackTest
 * With nimbus.letters.no-answer=rules: when the agent's service does not answer, or answers with an
 * error, the letter still goes to a team, the one the keyword rules choose. The agent is asked
 * once, and the letter gets no draft. Without the setting the route is as lecture 20.6 left it.
 */
@DirtiesContext
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = { "nimbus.letters.drafts=inline", "nimbus.letters.no-answer=rules",
    "camel.component.http.response-timeout=1000" })
class LabFallbackTest {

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

    @BeforeEach
    void healthyAgent() {
        AGENT.statuses.clear();
        AGENT.delays.clear();
        AGENT.answers.put("/internal/letters/triage", """
                {"letterId":"$letterId","team":"porting","customerId":null,"billId":null,"question":"","dropped":[]}""");
    }

    @Test
    void anAgentThatAnswersStillDecides() {
        FOLDERS.drop("LAB-1", "Will I get a final bill before you release my number?");

        Folders.waitFor(() -> !FOLDERS.in("porting").isEmpty(), Duration.ofSeconds(10));

        assertThat(FOLDERS.in("porting")).containsExactly("LAB-1.txt");
    }

    @Test
    void anAgentThatAnswersWithAnErrorLeavesTheLetterToTheRules() throws Exception {
        AGENT.statuses.put("/internal/letters/triage", 503);
        long before = AGENT.count("/internal/letters/triage");
        // The rules must read the letter. The request to the agent also holds its name, and "bill" is a billing word.
        FOLDERS.drop("LAB-BILL-2", "No signal since Monday. Customer 1077.");

        Folders.waitFor(() -> FOLDERS.in("network").contains("LAB-BILL-2.txt") || FOLDERS.in("billing").contains("LAB-BILL-2.txt"),
                Duration.ofSeconds(10));
        // An HTTP client that tries again would do so a second later.
        Thread.sleep(1500);

        assertThat(FOLDERS.in("network")).contains("LAB-BILL-2.txt");
        assertThat(FOLDERS.in("billing")).doesNotContain("LAB-BILL-2.txt");
        assertThat(AGENT.count("/internal/letters/triage") - before).isEqualTo(1);
    }

    @Test
    void anAgentThatDoesNotAnswerInTimeLeavesTheLetterToTheRules() {
        AGENT.delays.put("/internal/letters/triage", 3000L);
        FOLDERS.drop("LAB-3", "My bill is wrong. Customer 1042.");

        Folders.waitFor(() -> !FOLDERS.in("billing").isEmpty(), Duration.ofSeconds(10));

        assertThat(FOLDERS.in("billing")).contains("LAB-3.txt");
        assertThat(FOLDERS.inbox().resolve(".failed").toFile()).doesNotExist();
    }
}
