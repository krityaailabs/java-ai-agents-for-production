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
    void oneFailedTakeOfThreeIsUnsteadyAndDoesNotBlockByItself() {
        Verdict verdict = Gate.compare(BASE, scores("v4", "late-fee ok supported ok", "call-abroad found ok found", "roaming ok ok ok"));

        assertThat(kind(verdict, "late-fee")).isEqualTo(Kind.UNSTEADY);
        assertThat(verdict.blocked()).isFalse();
    }

    @Test
    void aCaseIsJudgedByMostOfItsTakesOnTheBaseBranchToo() {
        Scores base = scores("v4", "told ok found ok", "abroad found ok found");

        Verdict worse = Gate.compare(base, scores("v4", "told found found ok", "abroad found ok ok"));

        // One failed take of three on the base branch is not a known failure. Two of three here is a change.
        assertThat(kind(worse, "told")).isEqualTo(Kind.BROKEN);
        assertThat(kind(worse, "abroad")).isEqualTo(Kind.UNSTEADY);
        assertThat(kind(Gate.compare(base, base), "told")).isEqualTo(Kind.UNSTEADY);
        assertThat(kind(Gate.compare(base, base), "abroad")).isEqualTo(Kind.STILL);
        assertThat(kind(Gate.compare(base, scores("v5", "told ok ok ok", "abroad ok ok ok")), "told")).isEqualTo(Kind.FIXED);
    }

    @Test
    void moreNewlyUnsteadyCasesThanAreLetThroughBlock() {
        Scores base = scores("v4", "a ok ok ok", "b ok ok ok", "c ok ok ok");
        Scores now = scores("v5", "a ok found ok", "b supported ok ok", "c ok ok facts");

        assertThat(Gate.UNSTEADY_ALLOWED).isEqualTo(2);
        assertThat(Gate.compare(base, now).blocked()).isTrue();
        assertThat(Gate.compare(base, scores("v5", "a ok found ok", "b supported ok ok", "c ok ok ok")).blocked()).isFalse();
        // Unsteady on the base branch already: not new, and not counted.
        assertThat(Gate.compare(now, now).newlyUnsteady()).isZero();
        assertThat(Gate.compare(now, now).blocked()).isFalse();
    }

    @Test
    void aCaseThatPassedOnTheBaseBranchAndFailsMostTakesHereBlocks() {
        Verdict verdict = Gate.compare(BASE, scores("v5", "late-fee facts facts ok", "call-abroad found ok found", "roaming ok ok ok"));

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
