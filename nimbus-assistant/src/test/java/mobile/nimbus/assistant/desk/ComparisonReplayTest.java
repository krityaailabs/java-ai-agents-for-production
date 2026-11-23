package mobile.nimbus.assistant.desk;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;

import java.util.Optional;

import mobile.nimbus.assistant.BillingClient;
import mobile.nimbus.assistant.BillingClient.LatestBill;
import mobile.nimbus.assistant.assist.BillingAsRecorded;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * The whole question set, three recorded answers for each question, through both approaches.
 * The numbers in these assertions are the findings of the section, wrong answers included.
 */
@SpringBootTest(properties = { "nimbus.replay.port=18114", "nimbus.replay.max-delay-ms=0" })
class ComparisonReplayTest {

    @MockitoBean
    BillingClient billing;

    @Autowired
    Comparison comparison;

    @BeforeEach
    void billingAnswersAsRecorded() {
        BillingAsRecorded.teach(this.billing);
        given(this.billing.latestBill(1042))
            .willReturn(Optional.of(new LatestBill(90311, "2026-10", "1249.62", "INR", "2026-11-05", "UNPAID")));
    }

    @Test
    void theAgentAnswersMoreAndTwiceProposesAPaymentNobodyAskedFor() {
        String table = this.comparison.run("agent", 3, false, false);

        assertThat(table).contains("27 answers. right 25, wrong 2, declined 0.");
        assertThat(table).contains("proposed: recordPayment");
    }

    @Test
    void withAReadOnlyAgentBehindItTheRouterGivesNoWrongAnswerAndProposesNothing() {
        String table = this.comparison.run("desk", 3, false, false);

        assertThat(table).contains("27 answers. right 27, wrong 0, declined 0.");
    }

    @Test
    void theReadOnlyAgentWithNoRouterInFrontIsJustAsRightForFewerCalls() {
        String table = this.comparison.run("reader", 3, false, false);

        assertThat(table).contains("27 answers. right 27, wrong 0, declined 0. 51 model calls");
    }
}
