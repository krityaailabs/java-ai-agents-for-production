package mobile.nimbus.assistant.summary;

import java.util.List;
import java.util.stream.Collectors;

import mobile.nimbus.assistant.BillingClient.Bill;

/** Writes bills the way a person would read them aloud. This is what the model is given. */
final class BillText {

    private BillText() {
    }

    static String of(List<Bill> bills) {
        return bills.stream().map(BillText::of).collect(Collectors.joining("\n"));
    }

    private static String of(Bill bill) {
        var out = new StringBuilder("Bill %d, period %s, due %s, %s, total %s INR\n".formatted(bill.billId(),
                bill.period(), bill.dueDate(), bill.status(), bill.amountDue()));
        bill.lines().forEach(line -> out.append("  - %s: %s\n".formatted(line.description(), line.amount())));
        return out.toString();
    }
}
