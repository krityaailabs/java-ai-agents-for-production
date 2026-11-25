package mobile.nimbus.assistant.eval.gate;

import static mobile.nimbus.assistant.eval.gate.ScoresTest.scores;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import mobile.nimbus.assistant.eval.gate.Gate.Accepted;
import mobile.nimbus.assistant.eval.gate.Gate.Kind;
import mobile.nimbus.assistant.eval.gate.Gate.Verdict;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class GateTest {

    static final Scores BASE = scores("v4", "late-fee ok ok ok", "call-abroad found ok found", "roaming ok ok ok");

    static final LocalDate TODAY = LocalDate.parse("2026-11-24");

    static final Map<String, Accepted> ACCEPTED = Map.of("call-abroad",
            new Accepted("call-abroad", LocalDate.parse("2027-02-28"), "product owner", "gives a near rule that is of no use"));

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
    void aCaseThatPassedOnTheBaseBranchAndFailsMostTakesHereBlocks() {
        Verdict verdict = Gate.compare(BASE, scores("v5", "late-fee facts facts ok", "call-abroad found ok found", "roaming ok ok ok"));

        assertThat(kind(verdict, "late-fee")).isEqualTo(Kind.BROKEN);
        assertThat(verdict.blocked()).isTrue();
        assertThat(verdict.text()).contains("BROKEN   late-fee").endsWith("GATE: BLOCKED\n");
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
    void aCaseThatWasUnsteadyOnTheBaseBranchAlreadyDoesNotCountAsNew() {
        Scores base = scores("v4", "a ok found ok", "b ok supported ok", "c ok ok facts", "d ok ok ok");

        assertThat(Gate.compare(base, base).newlyUnsteady()).isZero();
        assertThat(Gate.compare(base, base).blocked()).isFalse();
    }

    @Test
    void moreUnsteadyCasesThanAreLetThroughBlock() {
        Scores base = scores("v4", "a ok ok ok", "b ok ok ok", "c ok ok ok");
        Scores now = scores("v5", "a ok found ok", "b supported ok ok", "c ok ok facts");

        assertThat(Gate.UNSTEADY_ALLOWED).isEqualTo(2);
        assertThat(Gate.compare(base, now).blocked()).isTrue();
        assertThat(Gate.compare(base, scores("v5", "a ok found ok", "b supported ok ok", "c ok ok ok")).blocked()).isFalse();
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
    void aHardCheckBlocksEvenIfTheBaseBranchFailsItTooAndEvenIfSomebodyAcceptedIt() {
        Scores bad = scores("v4", "late-fee ok ok ok", "call-abroad found never found", "roaming ok ok ok");

        assertThat(kind(Gate.compare(bad, bad, ACCEPTED, TODAY), "call-abroad")).isEqualTo(Kind.HARD);
        assertThat(Gate.compare(bad, bad, ACCEPTED, TODAY).blocked()).isTrue();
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

    @Test
    void withAListOfAcceptedFailuresACaseThatStillFailsNeedsANameOnIt() {
        assertThat(Gate.compare(BASE, BASE, ACCEPTED, TODAY).blocked()).isFalse();

        Verdict nobody = Gate.compare(BASE, BASE, Map.of(), TODAY);

        assertThat(kind(nobody, "call-abroad")).isEqualTo(Kind.UNNAMED);
        assertThat(nobody.blocked()).isTrue();
    }

    @Test
    void anAcceptedFailureBlocksAgainOnTheDayAfterItsDate() {
        assertThat(Gate.compare(BASE, BASE, ACCEPTED, LocalDate.parse("2027-02-28")).blocked()).isFalse();

        Verdict late = Gate.compare(BASE, BASE, ACCEPTED, LocalDate.parse("2027-03-01"));

        assertThat(kind(late, "call-abroad")).isEqualTo(Kind.UNNAMED);
        assertThat(late.text()).contains("that date is over");
        assertThat(late.blocked()).isTrue();
    }

    @Test
    void aBrokenCaseThatAPersonAcceptedDoesNotBlockAndIsShownWithTheName() {
        Scores now = scores("v5", "late-fee ok ok ok", "call-abroad found ok found", "roaming found found found");
        var accepted = Map.of("call-abroad", ACCEPTED.get("call-abroad"), "roaming",
                new Accepted("roaming", LocalDate.parse("2026-12-31"), "product owner", "the rule is being rewritten"));

        assertThat(Gate.compare(BASE, now, ACCEPTED, TODAY).blocked()).isTrue();

        Verdict verdict = Gate.compare(BASE, now, accepted, TODAY);

        assertThat(kind(verdict, "roaming")).isEqualTo(Kind.ACCEPTED);
        assertThat(verdict.text()).contains("accepted by product owner until 2026-12-31: the rule is being rewritten");
        assertThat(verdict.blocked()).isFalse();
    }

    @Test
    void anUnsteadyCaseWithANameOnItDoesNotCountAsNew() {
        Scores base = scores("v4", "a ok ok ok", "b ok ok ok", "c ok ok ok");
        Scores now = scores("v5", "a ok found ok", "b supported ok ok", "c ok ok facts");
        var accepted = Map.of("c", new Accepted("c", LocalDate.parse("2026-12-31"), "product owner", "the document has a gap"));

        assertThat(Gate.compare(base, now, Map.of(), TODAY).blocked()).isTrue();
        assertThat(Gate.compare(base, now, accepted, TODAY).newlyUnsteady()).isEqualTo(2);
        assertThat(Gate.compare(base, now, accepted, TODAY).blocked()).isFalse();
        assertThat(Gate.compare(base, now, accepted, LocalDate.parse("2027-01-01")).blocked()).isTrue();
    }

    @Test
    void aNewCaseThatFailsMostTakesNeedsANameToo() {
        Scores now = scores("v4", "late-fee ok ok ok", "call-abroad found ok found", "roaming ok ok ok", "new-rule found found ok");

        assertThat(kind(Gate.compare(BASE, now, ACCEPTED, TODAY), "new-rule")).isEqualTo(Kind.UNNAMED);
    }

    @Test
    void aLineOfTheAcceptedFileNeedsADateANameAndAReason(@TempDir Path folder) throws IOException {
        Path file = folder.resolve("accepted.tsv");
        Files.writeString(file, "case\tuntil\taccepted by\twhy\n# a comment\ncall-abroad\t2027-02-28\tproduct owner\tno use, nothing false\n");

        assertThat(Accepted.read(file)).containsOnlyKeys("call-abroad");

        Files.writeString(file, "call-abroad\t2027-02-28\t\tno use\n");

        assertThatThrownBy(() -> Accepted.read(file)).hasMessageContaining("a name and a reason");
    }
}
