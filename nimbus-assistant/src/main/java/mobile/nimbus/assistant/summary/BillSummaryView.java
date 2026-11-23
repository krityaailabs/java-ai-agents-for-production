package mobile.nimbus.assistant.summary;

import java.math.BigDecimal;
import java.util.List;

import mobile.nimbus.assistant.BillingClient.Bill;

/**
 * Everything the screen needs for one customer. The bills and the amount outstanding come from
 * billing and from arithmetic in Java. Only the summary comes from the model.
 *
 * @param outstanding the total of the bills that are UNPAID; a DISPUTED bill is not counted
 * @param doubts what the summary says that the bills do not support; empty when there is nothing
 */
public record BillSummaryView(int customerId, List<Row> bills, BigDecimal outstanding, BillSummary summary,
        List<String> doubts) {

    public record Row(String period, BigDecimal amount, String status) {
    }

    static BillSummaryView of(int customerId, List<Bill> bills, BillSummary summary) {
        List<Row> rows = bills.stream().map(bill -> new Row(bill.period(), bill.amountDue(), bill.status())).toList();
        BigDecimal outstanding = bills.stream()
            .filter(bill -> "UNPAID".equals(bill.status()))
            .map(Bill::amountDue)
            .reduce(BigDecimal.ZERO, BigDecimal::add);
        return new BillSummaryView(customerId, rows, outstanding, summary, SummaryCheck.doubts(bills, summary));
    }
}
