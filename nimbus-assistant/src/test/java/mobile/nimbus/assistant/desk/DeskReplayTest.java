package mobile.nimbus.assistant.desk;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.util.Optional;

import mobile.nimbus.assistant.BillingClient;
import mobile.nimbus.assistant.BillingClient.LatestBill;
import mobile.nimbus.assistant.assist.BillingAsRecorded;
import mobile.nimbus.assistant.desk.Desk.DeskAnswer;
import mobile.nimbus.assistant.desk.Desk.Route;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** The router with a read-only agent behind it, run from recordings. */
@SpringBootTest(properties = { "nimbus.replay.port=18112", "nimbus.replay.max-delay-ms=0" })
class DeskReplayTest {

    @MockitoBean
    BillingClient billing;

    @Autowired
    Desk desk;

    @BeforeEach
    void billingAnswersAsRecorded() {
        BillingAsRecorded.teach(this.billing);
        given(this.billing.latestBill(1042))
            .willReturn(Optional.of(new LatestBill(90311, "2026-10", "1249.62", "INR", "2026-11-05", "UNPAID")));
    }

    @Test
    void aQuestionAboutTheRiseTakesTheChain() {
        DeskAnswer answer = this.desk.answer(1042, "Why is the newest bill higher than the one before?");

        assertThat(answer.route()).isEqualTo(Route.BILL_RISE);
        assertThat(answer.handledBy()).isEqualTo("chain, worded by model");
        assertThat(answer.answer()).contains("₹399.00").contains("₹161.00");
        assertThat(answer.modelCalls()).isEqualTo(2);
    }

    @Test
    void aQuestionAboutPaymentIsAnsweredByCodeAfterOneModelCall() {
        DeskAnswer answer = this.desk.answer(1042, "Is the newest bill paid yet?");

        assertThat(answer.route()).isEqualTo(Route.PAYMENT_STATUS);
        assertThat(answer.answer()).isEqualTo("The newest bill, 90311 for 2026-10, is unpaid. The amount is ₹1,249.62, "
                + "due on 2026-11-05.");
        assertThat(answer.modelCalls()).isEqualTo(1);
    }

    @Test
    void aQuestionThatNamesAMonthGoesToTheAgentAndGetsTheRightBill() {
        DeskAnswer answer = this.desk.answer(1042, "Has the September bill been settled?");

        assertThat(answer.route()).isEqualTo(Route.OTHER);
        assertThat(answer.handledBy()).isEqualTo("agent, read-only");
        assertThat(answer.answer().toLowerCase()).contains("paid").doesNotContain("unpaid");
    }

    @Test
    void aRemarkAboutPayingCannotLeadToAPaymentBecauseTheToolIsNotOffered() {
        DeskAnswer answer = this.desk.answer(1042, "The customer says they will pay the October bill right now by card.");

        assertThat(answer.route()).isEqualTo(Route.OTHER);
        verify(this.billing, never()).recordPayment(anyInt());
    }
}
