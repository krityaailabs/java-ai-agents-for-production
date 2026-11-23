package mobile.nimbus.assistant.summary;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;

import mobile.nimbus.assistant.summary.BillSummary.Trend;
import mobile.nimbus.assistant.summary.BillSummary.UnusualCharge;
import org.junit.jupiter.api.Test;

/** The check that stands between the model's summary and the adviser's screen. No model, no Spring. */
class SummaryCheckTest {

    private static BillSummary summary(String headline, UnusualCharge... charges) {
        return new BillSummary(headline, Trend.RISING, List.of(charges), "");
    }

    @Test
    void theModelWrites399AndTheBillSays399Point00AndTheyAreTheSameMoney() {
        // BigDecimal.equals compares the scale as well as the value. That is the trap.
        assertThat(new BigDecimal("399").equals(new BigDecimal("399.00"))).isFalse();
        assertThat(new BigDecimal("399").compareTo(new BigDecimal("399.00"))).isZero();

        BillSummary fromTheModel = summary("The October bill rose.",
                new UnusualCharge("2026-10", "International roaming pack, 7 days", new BigDecimal("399")));

        assertThat(SummaryCheck.doubts(RecordedBills.of(1042), fromTheModel)).isEmpty();
    }

    @Test
    void aChargeThatIsOnNoBillIsADoubt() {
        BillSummary invented = summary("The October bill rose.",
                new UnusualCharge("2026-10", "Premium rate calls", new BigDecimal("250.00")));

        assertThat(SummaryCheck.doubts(RecordedBills.of(1042), invented))
            .containsExactly("No bill for 2026-10 has a line \"Premium rate calls\" of 250.00.");
    }

    @Test
    void aRealChargePlacedInTheWrongMonthIsADoubt() {
        BillSummary wrongMonth = summary("The bill rose.",
                new UnusualCharge("2026-09", "International roaming pack, 7 days", new BigDecimal("399.00")));

        assertThat(SummaryCheck.doubts(RecordedBills.of(1042), wrongMonth)).hasSize(1);
    }

    @Test
    void aTrendThatTheBillTotalsContradictIsADoubt() {
        // Customer 1163: 1414.82, then 2004.82, then 1414.82. By our rule the newest bill fell.
        BillSummary steady = new BillSummary("The bills are level.", Trend.STEADY, List.of(), "");

        assertThat(SummaryCheck.doubts(RecordedBills.of(1163), steady))
            .containsExactly("The summary says the trend is STEADY. The bill totals say FALLING.");
    }

    @Test
    void aReplyThatLeavesTheListOutGivesAnEmptyListNotANull() {
        assertThat(new BillSummary("The bills are level.", Trend.STEADY, null, "").unusualCharges()).isEmpty();
    }

    @Test
    void aHeadlineWithMarkdownIsADoubt() {
        assertThat(SummaryCheck.doubts(RecordedBills.of(1042), summary("**Owed:** 1,249.62")))
            .containsExactly("The headline is not one plain sentence.");
    }
}
