package mobile.nimbus.assistant.desk;

import static org.assertj.core.api.Assertions.assertThat;

import mobile.nimbus.assistant.BillingClient;
import mobile.nimbus.assistant.assist.BillingAsRecorded;
import mobile.nimbus.assistant.desk.BillRiseExplainer.Explained;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** The chain, run from a recording: fetch, compare, one model call for the wording, check. */
@SpringBootTest(properties = { "nimbus.replay.port=18113", "nimbus.replay.max-delay-ms=0" })
class ChainReplayTest {

    @MockitoBean
    BillingClient billing;

    @Autowired
    BillRiseController controller;

    @BeforeEach
    void billingAnswersAsRecorded() {
        BillingAsRecorded.teach(this.billing);
    }

    @Test
    void theModelWordsTheComparisonAndItsAmountsAreOurs() {
        Explained explained = this.controller.explained(1042).getBody();

        assertThat(explained.writtenBy()).isEqualTo("model");
        assertThat(explained.doubts()).isEmpty();
        assertThat(explained.modelCalls()).isEqualTo(1);
        assertThat(explained.answer()).contains("₹660.80").contains("₹399.00").contains("₹161.00");
    }

    @Test
    void withoutAModelCallTheSameFiguresComeFromATemplate() {
        var plain = this.controller.billRise(1042).getBody();

        assertThat(plain.answer()).startsWith("The 2026-10 bill is ₹660.80 higher than the 2026-09 bill");
    }
}
