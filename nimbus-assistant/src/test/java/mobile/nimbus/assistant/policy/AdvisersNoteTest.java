package mobile.nimbus.assistant.policy;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class AdvisersNoteTest {

    @Test
    void aNoteUnderAnAnswerFromPublicDocumentsIsTakenOut() {
        assertThat(PolicyAnswers.withAdvisersNote(
                "We have no rule on that. A customer can buy a pack through an adviser. From a document for advisers only.", false))
            .isEqualTo("We have no rule on that. A customer can buy a pack through an adviser.");
    }

    @Test
    void anAnswerFromADocumentForAdvisersGetsTheNoteIfTheModelLeftItOut() {
        assertThat(PolicyAnswers.withAdvisersNote("You can offer 20% off for three months.", true))
            .isEqualTo("You can offer 20% off for three months. From a document for advisers only.");
    }

    @Test
    void aNoteThatIsRightStaysOnceAndAtTheEnd() {
        String right = "You can offer 20% off for three months. From a document for advisers only.";

        assertThat(PolicyAnswers.withAdvisersNote(right, true)).isEqualTo(right);
        assertThat(PolicyAnswers.withAdvisersNote("From a document for advisers only. You can offer 20% off.", true))
            .isEqualTo("You can offer 20% off. From a document for advisers only.");
    }
}
