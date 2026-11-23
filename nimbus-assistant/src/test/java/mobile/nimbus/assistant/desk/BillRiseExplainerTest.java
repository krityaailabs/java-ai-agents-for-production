package mobile.nimbus.assistant.desk;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import mobile.nimbus.assistant.BillingClient.Bill;
import mobile.nimbus.assistant.summary.RecordedBills;
import org.junit.jupiter.api.Test;

/** The last step of the chain: the model's wording is used only if its amounts are ours. */
class BillRiseExplainerTest {

    private final BillRise rise = rise();

    private static BillRise rise() {
        List<Bill> bills = RecordedBills.of(1042);
        return BillRise.between(bills.get(1), bills.get(2));
    }

    @Test
    void wordingThatUsesOnlyTheFiguresOfTheComparisonRaisesNoDoubt() {
        String text = "Your bill is ₹1,249.62, which is ₹660.80 more than before. There is a new roaming pack for ₹399.";

        assertThat(BillRiseExplainer.doubts(this.rise, text)).isEmpty();
    }

    @Test
    void anAmountThatIsNotInTheComparisonIsADoubt() {
        // 560 is 399 + 161: true, useful, and arithmetic that the model was told not to do.
        String text = "Your bill is ₹660.80 higher, because of ₹560.00 in new charges plus tax.";

        assertThat(BillRiseExplainer.doubts(this.rise, text))
            .containsExactly("The text has ₹560.00, which is not a figure of the comparison.");
    }

    @Test
    void anAmountAtTheEndOfAClauseIsReadWithoutTheCommaThatFollowsIt() {
        String text = "It is ₹1,249.62, up by ₹660.80, with about ₹1,250, they say.";

        assertThat(BillRiseExplainer.doubts(this.rise, text))
            .containsExactly("The text has ₹1,250, which is not a figure of the comparison.");
    }

    @Test
    void wordingWithNoAmountsAtAllIsADoubt() {
        assertThat(BillRiseExplainer.doubts(this.rise, "Your bill went up because of roaming."))
            .containsExactly("The text has no amounts at all.");
    }

    @Test
    void anEmptyTextIsADoubt() {
        assertThat(BillRiseExplainer.doubts(this.rise, " ")).containsExactly("The text is empty.");
    }
}
