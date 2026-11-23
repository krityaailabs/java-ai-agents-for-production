package mobile.nimbus.assistant.summary;

import java.util.ArrayList;
import java.util.List;

import mobile.nimbus.assistant.BillingClient.Bill;
import mobile.nimbus.assistant.summary.BillSummary.Trend;
import mobile.nimbus.assistant.summary.BillSummary.UnusualCharge;

/** Compares what the model wrote with the bills it was given. Plain Java: no model call. */
final class SummaryCheck {

    private SummaryCheck() {
    }

    /** One sentence for each thing in the summary that the bills do not support. Empty means no doubts. */
    static List<String> doubts(List<Bill> bills, BillSummary summary) {
        var doubts = new ArrayList<String>();
        if (summary.headline() == null || summary.headline().isBlank()) {
            doubts.add("The headline is empty.");
        }
        else if (summary.headline().contains("**") || summary.headline().contains("\n")) {
            doubts.add("The headline is not one plain sentence.");
        }
        Trend computed = trendOf(bills);
        if (summary.trend() != computed) {
            doubts.add("The summary says the trend is %s. The bill totals say %s.".formatted(summary.trend(), computed));
        }
        for (UnusualCharge charge : summary.unusualCharges()) {
            if (!isOnTheBills(bills, charge)) {
                doubts.add("No bill for %s has a line \"%s\" of %s.".formatted(charge.period(), charge.description(),
                        charge.amount()));
            }
        }
        return doubts;
    }

    /** The rule the model is given in the field's description, applied to the same bills in Java. */
    static Trend trendOf(List<Bill> bills) {
        if (bills.size() < 2) {
            return Trend.STEADY;
        }
        int change = bills.getLast().amountDue().compareTo(bills.get(bills.size() - 2).amountDue());
        return change > 0 ? Trend.RISING : change < 0 ? Trend.FALLING : Trend.STEADY;
    }

    private static boolean isOnTheBills(List<Bill> bills, UnusualCharge charge) {
        return bills.stream()
            .filter(bill -> bill.period().equals(charge.period()))
            .flatMap(bill -> bill.lines().stream())
            .anyMatch(line -> line.description().equals(charge.description())
                    && line.amount().compareTo(charge.amount()) == 0);
    }
}
