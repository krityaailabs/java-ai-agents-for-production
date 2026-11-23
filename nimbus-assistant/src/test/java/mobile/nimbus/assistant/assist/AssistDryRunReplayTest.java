package mobile.nimbus.assistant.assist;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import mobile.nimbus.assistant.BillingClient;
import mobile.nimbus.assistant.assist.AssistController.Answer;
import mobile.nimbus.assistant.assist.AssistController.Decision;
import mobile.nimbus.assistant.assist.AssistController.Question;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * Dry run: the model, the proposal, the adviser's yes and every check are real. The one call
 * that would change billing is left out, and the tool says so.
 */
@SpringBootTest(properties = { "nimbus.replay.port=18089", "nimbus.replay.max-delay-ms=0",
        "nimbus.assist.dry-run=true" })
class AssistDryRunReplayTest {

    @MockitoBean
    BillingClient billing;

    @Autowired
    AssistController assist;

    @BeforeEach
    void billingAnswersAsRecorded() {
        BillingAsRecorded.teach(this.billing);
    }

    @Test
    void anAllowedPaymentIsNotSentToBillingAndTheAnswerSaysItWasADryRun() {
        String id = this.assist
            .assist(new Question(1042, "The customer says they will pay the October bill right now by card."))
            .getBody()
            .awaitingDecision();

        Answer answer = this.assist.decide(id, new Decision(true)).getBody();

        verify(this.billing, never()).recordPayment(anyInt());
        assertThat(answer.answer()).contains("dry run").contains("no payment was recorded");
    }
}
