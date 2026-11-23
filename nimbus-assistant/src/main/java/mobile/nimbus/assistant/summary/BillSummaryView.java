package mobile.nimbus.assistant.summary;

import java.math.BigDecimal;
import java.util.List;

import mobile.nimbus.assistant.BillingClient.Bill;

/**
 * Everything the screen needs for one customer. The bills and the amount outstanding come from
 * billing and from arithmetic in Java. Only the summary comes from the model.
 *
 * @param outstanding the total of the bills that are UNPAID; a DISPUTED bill is not counted
 * @param summary null when the model gave us nothing we could use
 * @param doubts what the summary says that the bills do not support; empty when there is nothing
 * @param problem why there is no summary, or null when there is one
 */
public record BillSummaryView(int customerId, List<Row> bills, BigDecimal outstanding, BillSummary summary,
        List<String> doubts, String problem) {

    public record Row(String period, BigDecimal amount, String status) {
    }

    static BillSummaryView of(int customerId, List<Bill> bills, BillSummary summary) {
        return new BillSummaryView(customerId, rows(bills), outstanding(bills), summary,
                SummaryCheck.doubts(bills, summary), null);
    }

    /** The screen still gets the bills and the total. It shows them without a summary. */
    static BillSummaryView withoutSummary(int customerId, List<Bill> bills, String problem) {
        return new BillSummaryView(customerId, rows(bills), outstanding(bills), null, List.of(), problem);
    }

    private static List<Row> rows(List<Bill> bills) {
        return bills.stream().map(bill -> new Row(bill.period(), bill.amountDue(), bill.status())).toList();
    }

    private static BigDecimal outstanding(List<Bill> bills) {
        return bills.stream()
            .filter(bill -> "UNPAID".equals(bill.status()))
            .map(Bill::amountDue)
            .reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
