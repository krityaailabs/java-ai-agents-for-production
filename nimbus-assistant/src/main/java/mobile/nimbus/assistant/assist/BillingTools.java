package mobile.nimbus.assistant.assist;

import java.util.List;

import mobile.nimbus.assistant.BillingClient;
import mobile.nimbus.assistant.BillingClient.Bill;
import mobile.nimbus.assistant.BillingClient.OwnedBill;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

/** What the model may ask billing for. Each method here is offered to the model as a tool. */
@Component
public class BillingTools {

    /** The key under which the controller puts the customer on the line into the tool context. */
    public static final String CUSTOMER_ID = "customerId";

    /** Billing keeps this many bills for a customer. */
    static final int MAX_BILLS = 3;

    private static final Logger log = LoggerFactory.getLogger(BillingTools.class);

    private final BillingClient billing;

    public BillingTools(BillingClient billing) {
        this.billing = billing;
    }

    @Effect(SideEffect.READS_ONLY)
    @Tool(description = "List the most recent bills of the customer on the line, with every charge line. "
            + "Bills come back oldest first. Amounts are in Indian rupees.")
    public List<Bill> recentBills(
            @ToolParam(description = "How many bills, counting back from the newest. Billing keeps three. "
                    + "Use 1 for the latest bill only.") int count,
            ToolContext context) {
        int customerId = customerOnTheLine(context);
        log.info("TOOL recentBills(count={}) for customer {}", count, customerId);
        if (count < 1 || count > MAX_BILLS) {
            // The message goes back to the model, so it says what would have been accepted.
            throw new ToolRefusal("count must be between 1 and " + MAX_BILLS + ", but was " + count);
        }
        return this.billing.lastBills(customerId, count);
    }

    @Effect(SideEffect.READS_ONLY)
    @Tool(description = "Get one bill of the customer on the line with every charge line, by its bill id. "
            + "Use this only when the adviser names a bill id.")
    public Bill bill(@ToolParam(description = "The bill id, a five-digit number such as 90311") int billId,
            ToolContext context) {
        int customerId = customerOnTheLine(context);
        log.info("TOOL bill(billId={}) for customer {}", billId, customerId);
        // A bill of somebody else gets the same answer as a bill that does not exist.
        return this.billing.billById(billId)
            .filter(owned -> owned.customerId() == customerId)
            .map(OwnedBill::bill)
            .orElseThrow(() -> new ToolRefusal("This customer has no bill with id " + billId));
    }

    /** Who the adviser is talking to. It comes from our own request, never from the model. */
    private static int customerOnTheLine(ToolContext context) {
        return (Integer) context.getContext().get(CUSTOMER_ID);
    }
}
