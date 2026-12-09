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

/** A billing letter that names its customer gets a draft from the agent, beside the letter, while the route waits. */
@DirtiesContext
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = "nimbus.letters.drafts=inline")
class DraftStepTest {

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
    void aDraftableLetterGetsADraftAndALetterWithoutACustomerGetsNone() throws Exception {
        AGENT.answers.put("/internal/letters/triage|L-1", """
                {"letterId":"L-1","team":"billing","customerId":1042,"billId":null,"question":"Is my bill paid?","dropped":[]}""");
        AGENT.answers.put("/internal/letters/triage|L-2", """
                {"letterId":"L-2","team":"billing","customerId":null,"billId":null,"question":"Is my bill paid?","dropped":[]}""");
        AGENT.answers.put("/internal/letters/draft", """
                {"letterId":"L-1","customerId":1042,"stop":"ANSWERED","answer":"Your newest bill is unpaid.","modelCalls":2,"toolCalls":1,"millis":1900,"repeat":false}""");
        FOLDERS.drop("L-1", "Is my bill paid? Customer 1042.");
        FOLDERS.drop("L-2", "Is my bill paid?");

        Folders.waitFor(() -> FOLDERS.in("billing").size() == 2, Duration.ofSeconds(10));

        assertThat(FOLDERS.in("drafts")).containsExactly("L-1.draft");
        assertThat(Files.readString(FOLDERS.out().resolve("drafts/L-1.draft"))).contains("customer 1042 as the letter says (not checked)")
            .contains("Your newest bill is unpaid.");
        assertThat(AGENT.count("/internal/letters/draft")).isEqualTo(1);
        assertThat(AGENT.calls.stream().filter(c -> c.path().endsWith("/draft")).findFirst().orElseThrow().body())
            .contains("\"customerId\":1042").contains("\"letterId\":\"L-1\"");
    }
}
