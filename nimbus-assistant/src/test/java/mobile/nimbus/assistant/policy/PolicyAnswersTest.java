package mobile.nimbus.assistant.policy;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import mobile.nimbus.assistant.policy.PolicyAnswers.Reply;
import mobile.nimbus.assistant.policy.PolicyAnswers.Source;
import mobile.nimbus.assistant.policy.PolicyIndex.Hit;
import org.junit.jupiter.api.Test;

/** The parts of answering that need no model: what the model is shown, and which of its sources we accept. */
class PolicyAnswersTest {

    private static final List<Hit> HITS = List.of(
            new Hit("1", 0.7, "late-payment", "Late payment fee", "Late payment", "2026-01", "PUBLIC", "The fee is ₹100."),
            new Hit("2", 0.6, "retention-offers", "RET-20", "Retention offers", "2026-05", "INTERNAL", "20% off."));

    @Test
    void theModelIsShownThePiecesWithNumbersAndThenTheQuestion() {
        String message = PolicyAnswers.withSources("How much is the fee?", HITS);

        assertThat(message).contains("[1] from the document \"Late payment\", version 2026-01\nThe fee is ₹100.")
            .contains("[2] from the document \"Retention offers\", version 2026-05")
            .endsWith("Question: How much is the fee?");
    }

    @Test
    void aPieceForAdvisersIsMarkedAsSuch() {
        String message = PolicyAnswers.withSources("Any offers?", HITS);

        assertThat(message).contains("version 2026-05, for advisers only\n").doesNotContain("2026-01, for advisers only");
    }

    @Test
    void aSourceCountsOnlyIfItIsTheNumberOfAPieceThatWasGiven() {
        var reply = new Reply(true, "The fee is ₹100.", List.of(1, 7, 0, 1));

        assertThat(PolicyAnswers.named(reply, HITS))
            .containsExactly(new Source("late-payment", "Late payment fee", "2026-01"));
    }

    @Test
    void anAnswerThatNamesNothingWeGaveHasNoSources() {
        assertThat(PolicyAnswers.named(new Reply(true, "The fee is ₹150.", List.of(9)), HITS)).isEmpty();
        assertThat(PolicyAnswers.named(new Reply(true, "The fee is ₹150.", null), HITS)).isEmpty();
    }
}
