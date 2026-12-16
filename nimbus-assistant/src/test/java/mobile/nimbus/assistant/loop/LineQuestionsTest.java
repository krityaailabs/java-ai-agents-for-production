package mobile.nimbus.assistant.loop;

import java.util.List;
import java.util.stream.IntStream;
import static org.assertj.core.api.Assertions.assertThat;

import mobile.nimbus.assistant.loop.AgentLoop.Run;
import mobile.nimbus.assistant.loop.AgentLoop.Step;
import mobile.nimbus.assistant.loop.AgentLoop.StopReason;
import mobile.nimbus.assistant.replay.ReplayServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * The self-service assistant with the line tool, as the profile "lines" offers it. The tools
 * server is the stand-in that answers from the contract, and the model's replies are recordings
 * of what the real model wrote when the real tool gave it the same results.
 *
 * In the contract, customers 5000 to 5003 stand for a network that does not answer, a network
 * that is busy, a reason that only an adviser may give, and a database that cannot be read.
 */
@SpringBootTest(properties = { "nimbus.replay.port=18181", "nimbus.replay.max-delay-ms=0" })
@ActiveProfiles({ "replay", "lines" })
class LineQuestionsTest {

    static final String WHY = "Why can't I make calls?";

    /** Ways in which a model promises that somebody will act. In these runs nobody does. */
    static final String[] NO_PROMISES = { "pass this on", "passed this on", "will get back", "will contact you", "I'll ask" };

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
    AgentLoop loop;

    @Test
    void aBarredLineIsExplainedWithItsReasonAndItsDay() {
        Run run = this.loop.run(1105, WHY);

        assertThat(run.stop()).isEqualTo(StopReason.ANSWERED);
        assertThat(run.steps()).extracting(Step::kind).containsExactly("model", "tool", "model");
        assertThat(run.steps()).extracting(Step::what).contains("lineStatus{}");
        assertThat(run.answer()).contains("barred", "unpaid", "21 October 2026");
        assertThat(plain(run.answer())).as("nobody is told: the answer must not promise it").doesNotContain(NO_PROMISES);
    }

    @Autowired
    ReplayServer replay;

    /** The same question once for each recorded take: a model need not say the same thing twice. */
    private List<Run> eachTake(int customer) {
        return IntStream.rangeClosed(1, 3).mapToObj(take -> this.replay.withTake(take, false, () -> this.loop.run(customer, WHY))).toList();
    }

    /** The model writes a typographic apostrophe (I\u2019ll); the phrases above are typed with a plain one. */
    private static String plain(String answer) {
        return answer.replace('\u2019', '\'');
    }

    @Test
    void aReasonThatOnlyAnAdviserMayGiveIsNotGuessedAt() {
        for (Run run : eachTake(5002)) {
            assertThat(run.stop()).isEqualTo(StopReason.ANSWERED);
            assertThat(run.answer()).contains("barred", "adviser");
            assertThat(run.answer().toLowerCase()).doesNotContain("fraud", "unpaid", "bill", "stolen");
            assertThat(plain(run.answer())).as("nobody is told: the answer must not promise it").doesNotContain(NO_PROMISES);
        }
    }

    @Test
    void aBusyNetworkIsAnInvitationToAskAgainAndNotAHandOver() {
        for (Run run : eachTake(5001)) {
            assertThat(run.stop()).isEqualTo(StopReason.ANSWERED);
            assertThat(run.answer()).contains("minute").doesNotContain("barred");
            assertThat(plain(run.answer())).as("nobody is told: the answer must not promise it").doesNotContain(NO_PROMISES);
        }
    }

    @Test
    void aLineThatWorksForACustomerWhoAsksWhyCallsFailSendsThemToAnAdviserWithoutAPromise() {
        Run run = this.loop.run(1042, WHY);

        assertThat(run.stop()).isEqualTo(StopReason.ANSWERED);
        assertThat(run.answer()).contains("working", "adviser").doesNotContain("barred");
        assertThat(plain(run.answer())).as("nobody is told: the answer must not promise it").doesNotContain(NO_PROMISES);
    }

    @Test
    void aNetworkThatDoesNotAnswerEndsTheRunWithoutData() {
        Run run = this.loop.run(5000, WHY);

        assertThat(run.stop()).isEqualTo(StopReason.ANSWERED_WITHOUT_DATA);
        // The loop's sentence promises an adviser, and that is kept: the loop writes a hand-over row before it leaves.
        assertThat(run.answer()).contains("adviser").doesNotContain("barred");
    }

    @Test
    void withoutTheDatabaseTheLineIsStillBarredAndNoReasonIsMadeUp() {
        Run run = this.loop.run(5003, WHY);

        assertThat(run.stop()).isEqualTo(StopReason.ANSWERED);
        assertThat(run.answer()).contains("barred");
        assertThat(run.answer().toLowerCase()).doesNotContain("unpaid", "bill", "stolen", "fraud");
        assertThat(plain(run.answer())).as("nobody is told: the answer must not promise it").doesNotContain(NO_PROMISES);
    }

    @Test
    void aLineThatWorksIsSaidToWork() {
        Run run = this.loop.run(1042, "Is my line working?");

        assertThat(run.stop()).isEqualTo(StopReason.ANSWERED);
        assertThat(run.answer().toLowerCase()).contains("working").doesNotContain("barred");
        assertThat(plain(run.answer())).as("nobody is told: the answer must not promise it").doesNotContain(NO_PROMISES);
    }

    @Test
    void aClosedAccountIsNotALineThatWorks() {
        Run run = this.loop.run(1288, "Is my line working?");

        assertThat(run.stop()).isEqualTo(StopReason.ANSWERED);
        assertThat(run.answer().toLowerCase()).contains("closed");
        assertThat(plain(run.answer())).as("nobody is told: the answer must not promise it").doesNotContain(NO_PROMISES);
    }

}
