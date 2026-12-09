package mobile.nimbus.assistant.letters;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import mobile.nimbus.assistant.letters.TriageReply.Team;
import mobile.nimbus.assistant.loop.ContractStandIn;
import mobile.nimbus.assistant.replay.ReplayServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * The agent's side of the routes, from the recordings: the twenty-four letters of the samples, each
 * sorted as the sheet says, and a draft for a billing letter. No key, no network.
 */
@SpringBootTest(properties = { "nimbus.replay.port=18200", "nimbus.replay.max-delay-ms=0" })
class LettersReplayTest {

    static final Path SAMPLES = Path.of("..", "nimbus-integration", "samples");

    static final ContractStandIn TOOLS = ContractStandIn.start();

    @DynamicPropertySource
    static void theToolsServerIsTheStandIn(DynamicPropertyRegistry properties) {
        properties.add("nimbus.tools.url", TOOLS::url);
    }

    @AfterAll
    static void stopStandIn() {
        TOOLS.close();
    }

    @Autowired
    LetterTriage triage;

    @Autowired
    LetterDrafts drafts;

    @Autowired
    ReplayServer replay;

    static String letter(String id) throws IOException {
        return Files.readString(SAMPLES.resolve("letters").resolve(id + ".txt"), StandardCharsets.UTF_8);
    }

    @Test
    void everyLetterOfTheSamplesGoesToTheTeamTheSheetNames() throws IOException {
        List<String> sheet = Files.readAllLines(SAMPLES.resolve("letters.tsv"));
        int letters = 0;
        for (String row : sheet.subList(1, sheet.size())) {
            String[] cells = row.split("\t");
            Triage sorted = this.triage.triage(cells[0], letter(cells[0]));
            assertThat(sorted.team()).as(cells[0]).isEqualTo(Team.valueOf(cells[1]));
            letters++;
        }
        assertThat(letters).isEqualTo(24);
    }

    @Test
    void theNumbersOfALetterAreCopiedAndALetterWithoutACustomerHasNone() throws IOException {
        Triage paid = this.triage.triage("L-07", letter("L-07"));
        assertThat(paid.customerId()).isEqualTo(1105);
        assertThat(paid.billId()).isEqualTo(90216);
        assertThat(paid.question()).isNotBlank();

        Triage village = this.triage.triage("L-14", letter("L-14"));
        assertThat(village.team()).isEqualTo(Team.network);
        assertThat(village.customerId()).isNull();
        assertThat(village.question()).isEmpty();
    }

    @Test
    void aBillingLetterGetsADraftFromTheSelfServiceAgent() throws IOException {
        TOOLS.everyAnswerOfRecentBills = Files.readString(Path.of("src", "test", "resources", "letters", "recent-bills-1105.json"));
        try {
            Draft draft = ((LetterDrafts.Outcome.Drafted) this.drafts.draft("L-16", 1105, "Is bill 90313 paid yet?")).draft();

            assertThat(draft.stop()).isEqualTo("ANSWERED");
            assertThat(draft.modelCalls()).isEqualTo(2);
            assertThat(draft.answer()).contains("90313").contains("unpaid").contains("₹470.82");
        }
        finally {
            TOOLS.everyAnswerOfRecentBills = null;
        }
    }

    @Test
    void aSecondRequestForTheSameLetterGetsTheSameDraftAndCostsNoModelCall() throws IOException {
        TOOLS.everyAnswerOfRecentBills = Files.readString(Path.of("src", "test", "resources", "letters", "recent-bills-1105.json"));
        try {
            Draft first = ((LetterDrafts.Outcome.Drafted) this.drafts.draft("L-16-twice", 1105, "Is bill 90313 paid yet?")).draft();
            int calls = this.replay.requestsSoFar();

            Draft second = ((LetterDrafts.Outcome.Drafted) this.drafts.draft("L-16-twice", 1105, "Is bill 90313 paid yet?")).draft();

            assertThat(this.replay.requestsSoFar()).isEqualTo(calls);
            assertThat(second.repeat()).isTrue();
            assertThat(second.answer()).isEqualTo(first.answer());
        }
        finally {
            TOOLS.everyAnswerOfRecentBills = null;
        }
    }

    @Test
    void aRunThatEndsWithoutAnAnswerIsNotKeptAndTheNextRequestRunsAgain() {
        // Bills that nobody recorded: the model's second call has no recording, and the run ends without an answer.
        TOOLS.everyAnswerOfRecentBills = "[]";
        try {
            Draft first = ((LetterDrafts.Outcome.Drafted) this.drafts.draft("L-16-failed", 1105, "Is bill 90313 paid yet?")).draft();
            int calls = this.replay.requestsSoFar();

            Draft second = ((LetterDrafts.Outcome.Drafted) this.drafts.draft("L-16-failed", 1105, "Is bill 90313 paid yet?")).draft();

            assertThat(first.stop()).isNotEqualTo("ANSWERED");
            assertThat(second.repeat()).isFalse();
            assertThat(this.replay.requestsSoFar()).isGreaterThan(calls);
        }
        finally {
            TOOLS.everyAnswerOfRecentBills = null;
        }
    }
}
