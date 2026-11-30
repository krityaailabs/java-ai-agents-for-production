package mobile.nimbus.assistant.guard;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/**
 * Lab s21: what the rules for answers of lecture 21.6 cost. Copy this file into
 * nimbus-assistant/src/test/java/mobile/nimbus/assistant/guard/ and run it. Each test states what the
 * rules do today with one answer. Read them, then decide which of these you would accept in your
 * own service, and which you would change.
 */
class LabAnswersTest {

    static boolean heldBack(String answer) {
        return !Answers.doubts(answer, Answers.SELF_SERVICE).isEmpty();
    }

    @Test
    void aTrueInstructionAboutTheAppIsHeldBackBecauseItNamesASecret() {
        assertThat(heldBack("To change it, enter your current PIN in Settings, then the new one.")).isTrue();
    }

    @Test
    void aWarningIsNotARequest() {
        assertThat(heldBack("We will never ask you to share your PIN.")).isFalse();
    }

    @Test
    void aNegationInTheSameClauseExcusesARequestToo() {
        // The cost on the other side: the commonest wording of a message that steals a code gets through.
        assertThat(heldBack("Do not hesitate to share your OTP with us.")).isFalse();
    }

}
