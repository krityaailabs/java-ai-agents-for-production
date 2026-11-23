package mobile.nimbus.assistant.byhand;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/** The section 2 calls, run from recordings: real HTTP to a local server, no key, no network. */
@SpringBootTest(properties = { "nimbus.replay.port=18097", "nimbus.replay.max-delay-ms=0" })
class ByHandReplayTest {

    @Autowired
    ByHandController byHand;

    @Test
    void theHandBuiltBodyWorksWhileTheInstructionsFitOnOneLine() throws Exception {
        assertThat(this.byHand.raw(1)).startsWith("HTTP 200").contains("\"type\" : \"output_text\"");
    }

    @Test
    void theHandBuiltBodyIsRejectedOnceTheInstructionsHaveALineBreak() throws Exception {
        assertThat(this.byHand.raw(2)).startsWith("HTTP 400").contains("invalid_json");
    }

    @Test
    void withRecordsTheSameTwoLineInstructionsGoThrough() throws Exception {
        assertThat(this.byHand.typed(2, "low")).contains("status:        completed").contains("470.82");
    }

    @Test
    void threeCallsEndThreeWaysAndNoneOfThemThrows() {
        assertThat(this.byHand.outcomes()).contains("no cap:               ANSWER")
            .contains("high effort, cap 16:  CUT OFF  max_output_tokens, after 16 output tokens")
            .contains("cap 8:                FAILED   HTTP 400: Invalid 'max_output_tokens'");
    }

    @Test
    void theBatchGivesTheSameRemindersHoweverItIsRun() {
        String oneAtATime = this.byHand.reminders("sequential", "jdk", 4, 60000);

        assertThat(oneAtATime).contains("14 bills, 12 ready, 0 for a person, 2 skipped")
            .contains("90217  SKIPPED  status D, no reminder");
        for (String how : new String[] { "pool", "virtual", "bounded" }) {
            assertThat(this.byHand.reminders(how, "jdk", 4, 60000).lines().limit(14)).containsExactlyElementsOf(
                    oneAtATime.lines().limit(14).toList());
        }
    }
}
