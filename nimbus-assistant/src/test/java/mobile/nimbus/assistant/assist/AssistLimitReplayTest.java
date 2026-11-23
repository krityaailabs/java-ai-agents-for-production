package mobile.nimbus.assistant.assist;

import static org.assertj.core.api.Assertions.assertThat;

import mobile.nimbus.assistant.BillingClient;
import mobile.nimbus.assistant.assist.AssistController.Answer;
import mobile.nimbus.assistant.assist.AssistController.Question;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** One tool call allowed for a question that needs two. The loop must stop, and say what it cost. */
@SpringBootTest(properties = { "nimbus.replay.port=18088", "nimbus.replay.max-delay-ms=0",
        "spring.ai.tools.limits.max-total-tool-calls=1" })
class AssistLimitReplayTest {

    @MockitoBean
    BillingClient billing;

    @Autowired
    AssistController assist;

    @BeforeEach
    void billingAnswersAsRecorded() {
        BillingAsRecorded.teach(this.billing);
    }

    @Test
    void aQuestionThatNeedsMoreToolCallsThanAllowedIsStoppedAndStillReportsItsTokens() {
        Answer answer = this.assist.assist(new Question(1042, "List the totals of the last twelve bills.")).getBody();

        assertThat(answer.answer()).startsWith("I stopped before finishing");
        // Two model calls were made and paid for before the limit was reached.
        assertThat(answer.promptTokens()).isGreaterThan(500);
    }

    @Test
    void aQuestionThatNeedsOneToolCallIsNotAffected() {
        Answer answer = this.assist.assist(new Question(1042, "What is the latest bill?")).getBody();

        assertThat(answer.answer()).contains("1,249.62");
    }
}
