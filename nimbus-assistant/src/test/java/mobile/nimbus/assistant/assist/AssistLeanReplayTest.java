package mobile.nimbus.assistant.assist;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;

import mobile.nimbus.assistant.BillingClient;
import mobile.nimbus.assistant.assist.AssistController.Answer;
import mobile.nimbus.assistant.assist.AssistController.Question;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * The same questions with the lean tools: a short list first, charge lines only on request.
 * The numbers in these tests are the trade-off between the two designs.
 */
@SpringBootTest(properties = { "nimbus.replay.port=18090", "nimbus.replay.max-delay-ms=0",
        "nimbus.assist.lean-tools=true" })
class AssistLeanReplayTest {

    @MockitoBean
    BillingClient billing;

    @Autowired
    AssistController assist;

    @BeforeEach
    void billingAnswersAsRecorded() {
        BillingAsRecorded.teach(this.billing);
    }

    @Test
    void aSimpleQuestionCostsFewerTokensBecauseNoChargeLinesComeBack() {
        Answer answer = this.assist.assist(new Question(1042, "What is the latest bill?")).getBody();

        // With the full tools the same question costs 672 input tokens.
        assertThat(answer.promptTokens()).isEqualTo(589);
    }

    @Test
    void aComparisonCostsMoreBecauseTheLinesNeedTwoMoreToolCallsAndAThirdModelCall() {
        Answer answer = this.assist.assist(new Question(1042, "Why is the newest bill higher than the one before?")).getBody();

        verify(this.billing).billById(90214);
        verify(this.billing).billById(90311);
        // With the full tools the same question costs 758 input tokens, in two model calls.
        assertThat(answer.promptTokens()).isEqualTo(1268);
        assertThat(answer.answer()).contains("roaming");
    }
}
