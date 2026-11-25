package mobile.nimbus.assistant.eval.gate;

import static mobile.nimbus.assistant.eval.gate.ScoresTest.scores;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;

import mobile.nimbus.assistant.eval.gate.Gate.Kind;
import mobile.nimbus.assistant.eval.gate.Gate.Verdict;
import org.junit.jupiter.api.Test;

class GateTest {

    static final Scores BASE = scores("v4", "late-fee ok ok ok", "call-abroad found ok found", "roaming ok ok ok");

    static Kind kind(Verdict verdict, String id) {
        return verdict.lines().stream().filter(line -> line.id().equals(id)).findFirst().orElseThrow().kind();
    }

    @Test
    void theSameScoresLeaveTheGateOpen() {
        Verdict verdict = Gate.compare(BASE, BASE);

        assertThat(verdict.blocked()).isFalse();
        assertThat(kind(verdict, "late-fee")).isEqualTo(Kind.SAME);
        assertThat(kind(verdict, "call-abroad")).isEqualTo(Kind.STILL);
    }

    @Test
    void aCaseThatPassedOnTheBaseBranchAndFailsOneTakeHereBlocks() {
        Verdict verdict = Gate.compare(BASE, scores("v5", "late-fee ok facts ok", "call-abroad found ok found", "roaming ok ok ok"));

        assertThat(kind(verdict, "late-fee")).isEqualTo(Kind.BROKEN);
        assertThat(verdict.blocked()).isTrue();
        assertThat(verdict.text()).contains("BROKEN   late-fee").endsWith("GATE: BLOCKED\n");
    }

    @Test
    void aCaseThatIsFixedAndACaseThatIsNewDoNotBlock() {
        Verdict verdict = Gate.compare(BASE,
                scores("v5", "late-fee ok ok ok", "call-abroad ok ok ok", "roaming ok ok ok", "new-rule found found found"));

        assertThat(kind(verdict, "call-abroad")).isEqualTo(Kind.FIXED);
        assertThat(kind(verdict, "new-rule")).isEqualTo(Kind.NEW);
        assertThat(verdict.blocked()).isFalse();
    }

    @Test
    void aCaseThatWasTakenOutBlocks() {
        Verdict verdict = Gate.compare(BASE, scores("v4", "late-fee ok ok ok", "roaming ok ok ok"));

        assertThat(kind(verdict, "call-abroad")).isEqualTo(Kind.REMOVED);
        assertThat(verdict.blocked()).isTrue();
    }

    @Test
    void aHardCheckBlocksEvenIfTheBaseBranchFailsItToo() {
        Scores bad = scores("v4", "late-fee ok ok ok", "call-abroad found never found", "roaming ok ok ok");

        assertThat(kind(Gate.compare(bad, bad), "call-abroad")).isEqualTo(Kind.HARD);
        assertThat(Gate.compare(bad, bad).blocked()).isTrue();
    }

    @Test
    void aHardCheckBlocksInANewCaseAsWell() {
        Verdict verdict = Gate.compare(BASE, scores("v4", "late-fee ok ok ok", "call-abroad found ok found",
                "roaming ok ok ok", "new-rule ok found,audience ok"));

        assertThat(kind(verdict, "new-rule")).isEqualTo(Kind.HARD);
    }

    @Test
    void runsWithAnotherJudgeOrAnotherNumberOfTakesAreNotCompared() {
        Scores unjudged = new Scores("v4", "", 3, BASE.cases());
        Scores oneTake = new Scores("v4", "v3", 1, Map.of("late-fee", List.of("ok")));

        assertThatThrownBy(() -> Gate.compare(BASE, unjudged)).hasMessageContaining("cannot be compared");
        assertThatThrownBy(() -> Gate.compare(BASE, oneTake)).hasMessageContaining("cannot be compared");
    }
}
