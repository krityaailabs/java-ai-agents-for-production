package mobile.nimbus.assistant.experiments;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * The section 1 experiments, run from recordings: no key, no network, no waiting. Each test
 * pins down one fact about how the model behaved on the day of recording.
 */
@SpringBootTest(properties = { "nimbus.replay.port=18098", "nimbus.replay.max-delay-ms=0" })
class ExperimentsReplayTest {

    @Autowired
    Experiments experiments;

    @Test
    void theSameRequestFiveTimesGivesFourWordingsAndOneAmount() {
        String report = this.experiments.repeat(5);

        assertThat(report).contains("distinct answers: 4 of 5")
            .contains("answers that state the amount 1249.62: 5 of 5");
    }

    @Test
    void fixingTheFormOfTheReplyGivesOneWordingOutOfFive() {
        String report = this.experiments.shape(5);

        assertThat(report).contains("distinct answers: 1 of 5")
            .contains("replies that parse and equal the bill we sent: 5 of 5");
    }

    @Test
    void moreReasoningEffortCostsMoreTokensForTheSameRightAnswer() {
        String report = this.experiments.effort();

        assertThat(report.lines().filter(line -> line.contains(" yes ")).count()).isEqualTo(4);
        assertThat(report).containsPattern("none\\s+7\\s+0\\s").containsPattern("high\\s+44\\s+35\\s");
    }

    @Test
    void aCapCanSpendEveryTokenOnReasoningAndReturnNothing() {
        String report = this.experiments.limit(40);

        assertThat(report).contains("finish reason:    LENGTH")
            .contains("reasoning tokens: 40")
            .contains("visible answer:   (nothing)");
    }

    @Test
    void thisModelRejectsTemperature() {
        String report = this.experiments.temperature(0);

        assertThat(report).contains("FAILED").contains("'temperature' is not supported with this model");
    }

    @Test
    void everyTurnOfAConversationSendsTheWholeConversationAgain() {
        String report = this.experiments.context();

        assertThat(report).containsPattern("1\\s+1265\\s+0\\s").containsPattern("5\\s+1547\\s+1492\\s+388\\s+\\d+\\s+7042");
    }

    @Test
    void latencyReportsOneLinePerCall() {
        String report = this.experiments.latency(5, 0);

        assertThat(report.lines().filter(line -> line.contains(" ms  out=")).count()).isEqualTo(5);
        assertThat(report).contains("completed: 5 of 5");
    }
}
