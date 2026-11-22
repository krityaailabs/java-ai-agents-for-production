package mobile.nimbus.assistant;

import java.util.Optional;

/** What the assistant needs from billing, in words a person would use. */
public interface BillingClient {

    record LatestBill(int billId, String period, String amountDue, String currency, String dueDate, String status) {
    }

    Optional<LatestBill> latestBill(int customerId);
}
