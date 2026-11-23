package mobile.nimbus.assistant.assist;

import java.util.List;

import mobile.nimbus.assistant.BillingClient;
import mobile.nimbus.assistant.BillingClient.Bill;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

/** What the model may ask billing for. Each method here is offered to the model as a tool. */
@Component
public class BillingTools {

    private static final Logger log = LoggerFactory.getLogger(BillingTools.class);

    private final BillingClient billing;

    public BillingTools(BillingClient billing) {
        this.billing = billing;
    }

    @Tool(description = "List the most recent bills of a customer, with every charge line. "
            + "Bills come back oldest first. Amounts are in Indian rupees.")
    public List<Bill> recentBills(
            @ToolParam(description = "The customer id given at the top of the conversation") int customerId,
            @ToolParam(description = "How many bills, counting back from the newest. Billing keeps three. "
                    + "Use 1 for the latest bill only.") int count) {
        log.info("TOOL recentBills(customerId={}, count={})", customerId, count);
        return this.billing.lastBills(customerId, count);
    }

    @Tool(description = "Get one bill with every charge line, by its bill id. "
            + "Use this only when the adviser names a bill id.")
    public Bill bill(@ToolParam(description = "The bill id, a five-digit number such as 90311") int billId) {
        log.info("TOOL bill(billId={})", billId);
        return this.billing.billById(billId)
            .orElseThrow(() -> new IllegalArgumentException("There is no bill with id " + billId))
            .bill();
    }
}
