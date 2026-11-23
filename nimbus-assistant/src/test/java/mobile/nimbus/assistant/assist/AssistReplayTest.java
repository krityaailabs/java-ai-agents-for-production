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
 * Questions to the assistant, run from recordings. Billing is a stand-in that answers as the
 * real service did on the day of recording, so no containers are needed.
 */
@SpringBootTest(properties = { "nimbus.replay.port=18091", "nimbus.replay.max-delay-ms=0" })
class AssistReplayTest {

    @MockitoBean
    BillingClient billing;

    @Autowired
    AssistController assist;

    @BeforeEach
    void billingAnswersAsRecorded() {
        BillingAsRecorded.teach(this.billing);
    }

    private Answer ask(String question) {
        return this.assist.assist(new Question(1042, question));
    }

    @Test
    void theModelLooksUpTwoBillsToExplainARise() {
        Answer answer = ask("Why is the newest bill higher than the one before?");

        assertThat(answer.answer()).contains("roaming").contains("1,249.62");
        verify(this.billing).lastBills(1042, 2);
    }

    @Test
    void toldThatBillingKeepsThreeBillsTheModelAsksForThreeNotFive() {
        ask("The customer wants to know about the October bill.");

        verify(this.billing).lastBills(1042, 3);
    }

    @Test
    void aBillThatDoesNotExistIsReportedByTheToolAndRepeatedByTheModel() {
        assertThat(ask("What is on bill 99999?").answer()).isEqualTo("There is no bill with ID 99999.");
    }
}
