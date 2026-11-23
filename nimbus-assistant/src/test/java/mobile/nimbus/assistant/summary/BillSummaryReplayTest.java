package mobile.nimbus.assistant.summary;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import mobile.nimbus.assistant.BillingClient;

/**
 * The bill summary, run from recordings. Billing is a stand-in that returns what the real
 * service returned on the day of recording, so no containers are needed.
 */
@SpringBootTest(properties = { "nimbus.replay.port=18096", "nimbus.replay.max-delay-ms=0" })
class BillSummaryReplayTest {

    @MockitoBean
    BillingClient billing;

    @Autowired
    BillSummaryService summaries;

    @BeforeEach
    void billingAnswersAsRecorded() {
        given(this.billing.lastBills(anyInt(), eq(3)))
            .willAnswer(call -> RecordedBills.of(call.getArgument(0, Integer.class)));
    }

    @Test
    void theFirstAttemptReturnsProseInWhateverLayoutTheModelChose() {
        assertThat(this.summaries.summarise(1042)).contains("1,249.62").doesNotContain("**");
        assertThat(this.summaries.summarise(1163)).startsWith("- **What changed:**");
    }

    @Test
    void aCustomerWithNoBillsCostsNoModelCall() {
        assertThat(this.summaries.summarise(9999)).isEqualTo("No bills found for customer 9999.");
    }

    @Test
    void theSameRequestCanComeBackAsARecord() {
        BillSummary summary = this.summaries.summary(1042).orElseThrow();

        assertThat(summary.trend()).isEqualTo(BillSummary.Trend.RISING);
        assertThat(summary.unusualCharges()).extracting(BillSummary.UnusualCharge::description)
            .containsExactly("International roaming pack, 7 days", "Data add-on 20 GB");
        assertThat(summary.headline()).doesNotContain("**");
    }

    @Test
    void noBillsMeansNoSummaryAndNoModelCall() {
        assertThat(this.summaries.summary(9999)).isEmpty();
    }
}
