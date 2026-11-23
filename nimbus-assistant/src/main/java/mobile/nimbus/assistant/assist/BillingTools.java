package mobile.nimbus.assistant.assist;

import java.util.List;

import mobile.nimbus.assistant.BillingClient;
import mobile.nimbus.assistant.BillingClient.Bill;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.stereotype.Component;

/** What the model may ask billing for. Each method here is offered to the model as a tool. */
@Component
public class BillingTools {

    private static final Logger log = LoggerFactory.getLogger(BillingTools.class);

    private final BillingClient billing;

    public BillingTools(BillingClient billing) {
        this.billing = billing;
    }

    @Tool(description = "List a customer's most recent bills with their charge lines")
    public List<Bill> recentBills(int customerId, int count) {
        log.info("TOOL recentBills(customerId={}, count={})", customerId, count);
        return this.billing.lastBills(customerId, count);
    }
}
