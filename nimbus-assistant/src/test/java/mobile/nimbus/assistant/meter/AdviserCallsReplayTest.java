package mobile.nimbus.assistant.meter;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;

import mobile.nimbus.assistant.BillingClient;
import mobile.nimbus.assistant.meter.AdviserCalls.Asked;
import mobile.nimbus.assistant.meter.AdviserCalls.Mode;
import mobile.nimbus.assistant.meter.AdviserCalls.Report;
import mobile.nimbus.assistant.team.TeamCase.Outcome;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * The thirty questions of the advisers' calls, from recordings, as the old screen and the new
 * screen send them. Billing is a stand-in that answers as it did on the day of recording.
 */
@SpringBootTest(properties = { "nimbus.replay.port=18235", "nimbus.replay.max-delay-ms=0",
        "nimbus.meter.calls=../docs/traffic/adviser-calls.json" })
class AdviserCallsReplayTest {

    @MockitoBean
    BillingClient billing;

    @Autowired
    AdviserCalls calls;

    @BeforeEach
    void billingAnswersAsRecorded() {
        TrafficBills.teach(this.billing);
    }

    static double averageInput(Report report, int turn) {
        return report.answers().stream().filter(asked -> asked.turn() == turn).mapToLong(Asked::inputTokens).average().orElse(0);
    }

    @Test
    void theSameThirtyQuestionsSendFarMoreWhenACallIsOneConversation() {
        Report apart = this.calls.run(Mode.APART, 1);
        Report together = this.calls.run(Mode.CALLS, 1);

        assertThat(apart.answers()).hasSize(30);
        assertThat(together.answers()).hasSize(30);
        assertThat(together.inputTokens()).isGreaterThan(2 * apart.inputTokens());
        // The sixth question of a call carries the five before it, and every bill looked up for them.
        assertThat(averageInput(together, 6)).isGreaterThan(3 * averageInput(together, 1));
        assertThat(apart.answers()).allSatisfy(asked -> assertThat(asked.turn()).isEqualTo(1));
    }

    @Test
    void everyAnswerIsScoredAndPricedAndNothingIsLeftUnpriced() {
        Report together = this.calls.run(Mode.CALLS, 1);

        assertThat(together.unpriced()).isZero();
        assertThat(together.answers()).allSatisfy(asked -> {
            assertThat(asked.dollars()).isGreaterThan(BigDecimal.ZERO);
            assertThat(asked.outcome()).isNotNull();
        });
        assertThat(together.count(Outcome.RIGHT) + together.count(Outcome.WRONG) + together.count(Outcome.DECLINED)).isEqualTo(30);
        assertThat(together.dollars())
            .isEqualByComparingTo(together.answers().stream().map(Asked::dollars).reduce(BigDecimal.ZERO, BigDecimal::add));
    }
}
