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
 * The same two extra attempts are allowed, but the injected failure is a 400. A request the
 * provider calls wrong will be just as wrong the second time, and the client does not send it again.
 */
@SpringBootTest(properties = { "nimbus.replay.port=18092", "nimbus.replay.max-delay-ms=0",
        "nimbus.replay.fail-first=1", "nimbus.replay.fail-status=400", "spring.ai.openai.max-retries=2" })
class BillSummaryNoRetryReplayTest {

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
    void aBadRequestIsNotTriedAgain() {
        BillSummaryView view = this.summaries.summary(1042).orElseThrow();

        // Had the client retried, the second arrival would have been answered from the recording.
        assertThat(view.summary()).isNull();
        assertThat(view.problem()).startsWith("BadRequestException: 400");
    }
}
