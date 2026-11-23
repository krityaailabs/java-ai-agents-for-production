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
 * Replay answers after 1.5 seconds here, and the summary is allowed half a second. The model's
 * answer is on its way and we stop waiting for it.
 */
@SpringBootTest(properties = { "nimbus.replay.port=18094", "nimbus.replay.recorded-speed=true",
        "nimbus.replay.max-delay-ms=1500", "nimbus.summary.timeout=500ms" })
class BillSummaryTimeoutReplayTest {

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
    void aSlowModelCostsTheScreenHalfASecondNotTheWholeAnswer() {
        long started = System.nanoTime();

        BillSummaryView view = this.summaries.summary(1042).orElseThrow();

        long elapsedMs = (System.nanoTime() - started) / 1_000_000;
        assertThat(view.summary()).isNull();
        assertThat(view.problem()).containsAnyOf("timeout", "timed out");
        assertThat(view.bills()).hasSize(3);
        assertThat(elapsedMs).isBetween(400L, 1400L);
    }
}
