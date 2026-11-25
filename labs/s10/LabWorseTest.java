package mobile.nimbus.assistant.eval.gate;

import static mobile.nimbus.assistant.eval.gate.ScoresTest.scores;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.Map;

import mobile.nimbus.assistant.eval.gate.Gate.Accepted;
import mobile.nimbus.assistant.eval.gate.Gate.Kind;
import mobile.nimbus.assistant.eval.gate.Gate.Verdict;
import org.junit.jupiter.api.Test;

/**
 * Lab of section 10. Copy this file to
 * nimbus-assistant/src/test/java/mobile/nimbus/assistant/eval/gate/ and make it pass.
 *
 * The gate has a gap. A case that already fails most takes on the base branch is "still failing"
 * whatever it does here. The instructions v2 turned call-abroad from two failed takes of three into three
 * of three, and added a second failed check, and the gate had nothing to say about it.
 *
 * The rule to add: a case that failed some takes on the base branch, but not all, and fails every
 * take here, is WORSE. It blocks, and a line in the file of accepted failures does not change that:
 * the failure that was accepted is not the failure that is here.
 */
class LabWorseTest {

    static final LocalDate TODAY = LocalDate.parse("2026-11-24");

    static final Map<String, Accepted> ACCEPTED = Map.of("call-abroad",
            new Accepted("call-abroad", LocalDate.parse("2027-01-31"), "owner of the tariff rules", "no use, nothing false"));

    static final Scores BASE = scores("v4", "late-fee ok ok ok", "call-abroad found ok found");

    static Kind kind(Verdict verdict, String id) {
        return verdict.lines().stream().filter(line -> line.id().equals(id)).findFirst().orElseThrow().kind();
    }

    @Test
    void aKnownFailureThatNowFailsEveryTakeIsWorseAndBlocksEvenIfItWasAccepted() {
        Verdict verdict = Gate.compare(BASE, scores("v2", "late-fee ok ok ok", "call-abroad found,wording found found"),
                ACCEPTED, TODAY);

        // Kind.valueOf, so that this file compiles before the gate has the new kind.
        assertThat(kind(verdict, "call-abroad")).isEqualTo(Kind.valueOf("WORSE"));
        assertThat(verdict.blocked()).isTrue();
        assertThat(verdict.text()).contains("WORSE    call-abroad");
    }

    @Test
    void aKnownFailureThatFailsAsOftenAsBeforeOrLessIsNotWorse() {
        Verdict same = Gate.compare(BASE, scores("v4", "late-fee ok ok ok", "call-abroad ok found found"), ACCEPTED, TODAY);
        Verdict less = Gate.compare(BASE, scores("v4", "late-fee ok ok ok", "call-abroad ok found ok"), ACCEPTED, TODAY);

        assertThat(kind(same, "call-abroad")).isEqualTo(Kind.STILL);
        assertThat(kind(less, "call-abroad")).isEqualTo(Kind.UNSTEADY);
        assertThat(same.blocked()).isFalse();
    }

    @Test
    void aCaseThatPassedEveryTakeOnTheBaseBranchIsBrokenAsBefore() {
        Scores base = scores("v4", "late-fee ok ok ok", "call-abroad ok ok ok");

        assertThat(kind(Gate.compare(base, scores("v2", "late-fee ok ok ok", "call-abroad found found found"), Map.of(), TODAY),
                "call-abroad")).isEqualTo(Kind.BROKEN);
    }

    @Test
    void aCaseThatFailedEveryTakeOnTheBaseBranchAlreadyIsNotWorse() {
        Scores base = scores("v4", "late-fee ok ok ok", "call-abroad found found found");

        assertThat(kind(Gate.compare(base, base, ACCEPTED, TODAY), "call-abroad")).isEqualTo(Kind.STILL);
    }
}
