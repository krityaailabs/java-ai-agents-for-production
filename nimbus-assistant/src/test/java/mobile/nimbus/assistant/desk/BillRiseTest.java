package mobile.nimbus.assistant.desk;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;

import mobile.nimbus.assistant.BillingClient.Bill;
import mobile.nimbus.assistant.BillingClient.Line;
import mobile.nimbus.assistant.desk.BillRise.Change;
import mobile.nimbus.assistant.summary.RecordedBills;
import org.junit.jupiter.api.Test;

/** The comparison of two bills is arithmetic, so it is tested like arithmetic. */
class BillRiseTest {

    private static BigDecimal amount(String value) {
        return new BigDecimal(value);
    }

    @Test
    void theOctoberBillOfCustomer1042IsHigherByTwoNewChargesAndTheTaxOnThem() {
        List<Bill> bills = RecordedBills.of(1042);

        BillRise rise = BillRise.between(bills.get(1), bills.get(2));

        assertThat(rise.difference()).isEqualByComparingTo("660.80");
        assertThat(rise.changes()).extracting(Change::description)
            .containsExactly("International roaming pack, 7 days", "Data add-on 20 GB", "Tax at 18%");
        assertThat(rise.changes()).extracting(Change::difference)
            .usingElementComparator(BigDecimal::compareTo)
            .containsExactly(amount("399.00"), amount("161.00"), amount("100.80"));
        // The parts add up to the whole. If they ever do not, the bills have a line this code does not see.
        assertThat(rise.changes().stream().map(Change::difference).reduce(BigDecimal.ZERO, BigDecimal::add))
            .isEqualByComparingTo(rise.difference());
    }

    @Test
    void twoEqualBillsHaveNoChanges() {
        List<Bill> bills = RecordedBills.of(1042);

        BillRise rise = BillRise.between(bills.get(0), bills.get(1));

        assertThat(rise.difference()).isEqualByComparingTo("0");
        assertThat(rise.changes()).isEmpty();
        assertThat(rise.inWords()).startsWith("The 2026-09 bill is the same as the 2026-08 bill");
    }

    @Test
    void aChargeThatIsGoneCountsAsAFall() {
        var before = new Bill(1, "2026-01", amount("150.00"), "2026-02-05", "PAID",
                List.of(new Line("RC", "Plan", amount("100.00")), new Line("ROAM", "Roaming", amount("50.00"))));
        var after = new Bill(2, "2026-02", amount("100.00"), "2026-03-05", "UNPAID",
                List.of(new Line("RC", "Plan", amount("100.00"))));

        BillRise rise = BillRise.between(before, after);

        assertThat(rise.inWords()).isEqualTo(
                "The 2026-02 bill is ₹50.00 lower than the 2026-01 bill: ₹100.00 against ₹150.00. Gone: Roaming, ₹50.00.");
    }
}
