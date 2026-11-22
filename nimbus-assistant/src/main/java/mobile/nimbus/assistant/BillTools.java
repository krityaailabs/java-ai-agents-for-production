package mobile.nimbus.assistant;

import org.springframework.ai.tool.annotation.Tool;
import org.springframework.stereotype.Component;

/** The one thing the model is allowed to do in section 0: look up a customer's newest bill. */
@Component
public class BillTools {

    private final BillingClient billing;

    public BillTools(BillingClient billing) {
        this.billing = billing;
    }

    @Tool(description = "Look up the most recent bill for a Nimbus Mobile customer by customer id")
    public BillingClient.LatestBill latestBill(int customerId) {
        return this.billing.latestBill(customerId)
            .orElseThrow(() -> new IllegalArgumentException("No bills found for customer " + customerId));
    }
}
