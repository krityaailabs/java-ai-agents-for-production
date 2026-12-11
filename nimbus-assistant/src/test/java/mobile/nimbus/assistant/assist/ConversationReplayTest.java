package mobile.nimbus.assistant.assist;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import mobile.nimbus.assistant.BillingClient;
import mobile.nimbus.assistant.assist.AssistController.Answer;
import mobile.nimbus.assistant.assist.AssistController.Question;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** A conversation of several questions, run from recordings, with its messages in a database. */
@SpringBootTest(properties = { "nimbus.replay.port=18110", "nimbus.replay.max-delay-ms=0" })
class ConversationReplayTest {

    static final String WHAT_THE_CUSTOMER_SAID = "The customer says the roaming pack was bought by mistake on 3 October.";

    @MockitoBean
    BillingClient billing;

    @Autowired
    AssistController assist;

    @BeforeEach
    void billingAnswersAsRecorded() {
        BillingAsRecorded.teach(this.billing);
    }

    @Test
    void theThirdQuestionIsAnsweredFromWhatWasSaidInTheFirst() {
        Answer first = this.assist.assist(new Question(1042, WHAT_THE_CUSTOMER_SAID)).getBody();
        String conversation = first.conversation();
        this.assist.assist(new Question(1042, "Why is the newest bill higher than the one before?", conversation));

        Answer note = this.assist
            .assist(new Question(1042, "Write a two-line note for the disputes team with what the customer told us.",
                    conversation))
            .getBody();

        assertThat(note.answer()).contains("by mistake").contains("3 October");
        // The bills were fetched once, in the first turn. Later turns read them from the conversation.
        verify(this.billing, times(1)).lastBills(anyInt(), anyInt());
    }

    @Test
    void aConversationAboutOneCustomerCannotBeContinuedForAnother() {
        String conversation = this.assist.assist(new Question(1042, WHAT_THE_CUSTOMER_SAID)).getBody().conversation();

        var reply = this.assist.assist(new Question(1105,
                "Remind me, what was the roaming charge we talked about, and on which bill?", conversation));

        assertThat(reply.getStatusCode().value()).isEqualTo(404);
    }

    @Test
    void aConversationThatWasNeverStartedIsNotFound() {
        var reply = this.assist.assist(new Question(1042, "What is the latest bill?", "no-such-conversation"));

        assertThat(reply.getStatusCode().value()).isEqualTo(404);
    }
}
