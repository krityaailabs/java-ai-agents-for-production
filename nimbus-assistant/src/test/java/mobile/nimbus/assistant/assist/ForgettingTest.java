package mobile.nimbus.assistant.assist;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;

import mobile.nimbus.assistant.BillingClient;
import mobile.nimbus.assistant.assist.AssistController.Question;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** What is deleted when a customer's data must go, and when a conversation's time is up. */
@SpringBootTest(properties = { "nimbus.replay.port=18111", "nimbus.replay.max-delay-ms=0" })
class ForgettingTest {

    @MockitoBean
    BillingClient billing;

    @Autowired
    AssistController assist;

    @Autowired
    Forgetting forgetting;

    @Autowired
    Conversations conversations;

    @Autowired
    PendingDecisions pending;

    @BeforeEach
    void billingAnswersAsRecorded() {
        BillingAsRecorded.teach(this.billing);
    }

    @Test
    void erasingOneCustomerRemovesTheirConversationsAndDecisionsAndNobodyElses() {
        var proposal = this.assist
            .assist(new Question(1042, "The customer says they will pay the October bill right now by card."))
            .getBody();
        String other = this.conversations.open(1105);
        this.conversations.add(other, new UserMessage("A question about another customer."));

        var forgotten = this.forgetting.forget(1042);

        assertThat(forgotten.conversations()).isGreaterThanOrEqualTo(1);
        assertThat(this.conversations.belongsTo(proposal.conversation(), 1042)).isFalse();
        assertThat(this.pending.find(proposal.awaitingDecision())).isEmpty();
        assertThat(this.conversations.belongsTo(other, 1105)).isTrue();
    }

    @Test
    void aSettledDecisionStaysAsARecordButLosesItsAnswerText() {
        var proposal = this.assist
            .assist(new Question(1042, "The customer says they will pay the October bill right now by card."))
            .getBody();
        this.assist.decide(proposal.awaitingDecision(), new AssistController.Decision(false));

        this.forgetting.forget(1042);

        var row = this.pending.find(proposal.awaitingDecision()).orElseThrow();
        assertThat(row.status()).isEqualTo(PendingDecisions.DONE);
        assertThat(row.outcome()).isNull();
        // And a decision can no longer be sent to it: its conversation is gone.
        assertThat(this.assist.decide(proposal.awaitingDecision(), new AssistController.Decision(true))
            .getStatusCode()
            .value()).isEqualTo(404);
    }

    @Test
    void aConversationIsDeletedOnlyOnceItsTimeIsUp() {
        String conversation = this.conversations.open(1163);

        assertThat(this.conversations.forgetExpired(Instant.now())).isZero();
        assertThat(this.conversations.belongsTo(conversation, 1163)).isTrue();

        // Seen from two days ahead, its 24 hours are over.
        assertThat(this.conversations.forgetExpired(Instant.now().plus(Duration.ofDays(2)))).isGreaterThanOrEqualTo(1);
        assertThat(this.conversations.belongsTo(conversation, 1163)).isFalse();
    }
}
