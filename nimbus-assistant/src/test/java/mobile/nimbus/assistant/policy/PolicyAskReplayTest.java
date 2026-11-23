package mobile.nimbus.assistant.policy;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * The assistant before it is given any document: the recorded answers of the model alone.
 * This test pins down what was recorded, including an answer that is wrong.
 */
@SpringBootTest(properties = { "nimbus.replay.port=18116" })
class PolicyAskReplayTest {

    @Autowired
    PolicyAnswers answers;

    @Test
    void withoutDocumentsTheModelSaysItDoesNotKnowOurFee() {
        assertThat(this.answers.answer("How much is the late payment fee, and when is it charged?").answer())
            .doesNotContain("₹");
    }

    @Test
    void andItMakesUpATimeLimitThatIsNotOurs() {
        // Our policy says 60 days. Nothing told the model so.
        assertThat(this.answers.answer("How long do I have to dispute a bill?").answer()).contains("3 months");
    }
}
