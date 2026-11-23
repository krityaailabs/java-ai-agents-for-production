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
 * The summary with an output cap of 40 tokens, which the model spends before it writes anything.
 * The recording is the provider's real answer to that request.
 */
@SpringBootTest(properties = { "nimbus.replay.port=18095", "nimbus.replay.max-delay-ms=0",
        "nimbus.summary.max-output-tokens=40" })
class BillSummaryCutOffReplayTest {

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
    void whenTheReplyIsCutOffTheScreenStillGetsTheBillsAndTheTotal() {
        BillSummaryView view = this.summaries.summary(1042).orElseThrow();

        assertThat(view.summary()).isNull();
        assertThat(view.problem()).startsWith("MismatchedInputException");
        assertThat(view.bills()).hasSize(3);
        assertThat(view.outstanding()).isEqualByComparingTo("1249.62");
    }
}
