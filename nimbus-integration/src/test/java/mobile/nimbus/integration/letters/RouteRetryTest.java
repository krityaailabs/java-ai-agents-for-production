package mobile.nimbus.integration.letters;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** The route asks again when nothing was started, and the letter goes on: one busy minute is not a lost letter. */
@DirtiesContext
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = "nimbus.letters.drafts=inline")
class RouteRetryTest {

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
    void anAgentThatIsBusyTwiceSortsTheLetterOnTheThirdRequest() {
        AGENT.answers.put("/internal/letters/triage", """
                {"letterId":"$letterId","team":"network","customerId":null,"billId":null,"question":"","dropped":[]}""");
        AGENT.busyFor.put("/internal/letters/triage", new AtomicInteger(2));
        FOLDERS.drop("L-r1", "No signal since Monday.");

        Folders.waitFor(() -> FOLDERS.in("network").contains("L-r1.txt"), Duration.ofSeconds(20));

        assertThat(AGENT.count("/internal/letters/triage")).isEqualTo(3);
        assertThat(FOLDERS.inbox().resolve(".failed").resolve("L-r1.txt")).doesNotExist();
    }

    @Test
    void anAnswerOf500IsNotAskedAgain() throws Exception {
        long before = AGENT.count("/internal/letters/triage");
        AGENT.statuses.put("/internal/letters/triage", 500);
        try {
            FOLDERS.drop("L-r2", "No signal since Monday.");

            Folders.waitFor(() -> FOLDERS.inbox().resolve(".failed").resolve("L-r2.txt").toFile().exists(), Duration.ofSeconds(10));
            Thread.sleep(1500);

            assertThat(AGENT.count("/internal/letters/triage") - before).isEqualTo(1);
        }
        finally {
            AGENT.statuses.remove("/internal/letters/triage");
        }
    }
}
