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
 * The replay server answers the first two arrivals of each request with a 503 of its own making,
 * and the client is allowed two extra attempts. The third attempt gets the recorded answer.
 */
@SpringBootTest(properties = { "nimbus.replay.port=18093", "nimbus.replay.max-delay-ms=0",
        "nimbus.replay.fail-first=2", "spring.ai.openai.max-retries=2" })
class BillSummaryRetryReplayTest {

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
    void twoFailuresAndTwoRetriesStillGiveASummaryAndTheWaitingShows() {
        long started = System.nanoTime();

        BillSummaryView view = this.summaries.summary(1042).orElseThrow();

        long elapsedMs = (System.nanoTime() - started) / 1_000_000;
        assertThat(view.problem()).isNull();
        assertThat(view.summary().trend()).isEqualTo(BillSummary.Trend.RISING);
        // The client waits between attempts, longer each time. The recorded answer itself takes no time here.
        assertThat(elapsedMs).isGreaterThan(700);
    }
}
