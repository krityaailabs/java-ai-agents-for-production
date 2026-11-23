package mobile.nimbus.assistant;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

/** What the assistant needs from billing, in words a person would use. */
public interface BillingClient {

    record LatestBill(int billId, String period, String amountDue, String currency, String dueDate, String status) {
    }

    /** One charge on a bill, in rupees. */
    record Line(String code, String description, BigDecimal amount) {
    }

    /** A whole bill with its charges. Period is YYYY-MM, amounts are in rupees. */
    record Bill(int billId, String period, BigDecimal amountDue, String dueDate, String status, List<Line> lines) {
    }

    Optional<LatestBill> latestBill(int customerId);

    /** The customer's newest bills with their lines, oldest first. Empty when the customer has none. */
    List<Bill> lastBills(int customerId, int count);
}
