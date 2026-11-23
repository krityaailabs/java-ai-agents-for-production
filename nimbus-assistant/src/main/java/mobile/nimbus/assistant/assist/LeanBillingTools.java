package mobile.nimbus.assistant.assist;

import java.math.BigDecimal;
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

/**
 * The same two tools with a different cut. The list returns one short line per bill and no
 * charges; the charges of a bill must be asked for, one bill at a time.
 */
@Component
public class LeanBillingTools {

    /** What the model gets for each bill in the list: enough to pick one, and nothing else. */
    public record BillHeader(int billId, String period, BigDecimal amountDue, String dueDate, String status) {
    }

    private static final Logger log = LoggerFactory.getLogger(LeanBillingTools.class);

    private final BillingClient billing;

    public LeanBillingTools(BillingClient billing) {
        this.billing = billing;
    }

    @Effect(SideEffect.READS_ONLY)
    @Tool(description = "List the most recent bills of the customer on the line: id, period, total, due date "
            + "and status, without charge lines. Bills come back oldest first. Amounts are in Indian rupees.")
    public List<BillHeader> recentBills(
            @ToolParam(description = "How many bills, counting back from the newest. Billing keeps three. "
                    + "Use 1 for the latest bill only.") int count,
            ToolContext context) {
        int customerId = (Integer) context.getContext().get(BillingTools.CUSTOMER_ID);
        log.info("TOOL recentBills(count={}) for customer {} (headers only)", count, customerId);
        if (count < 1 || count > BillingTools.MAX_BILLS) {
            throw new ToolRefusal(
                    "count must be between 1 and " + BillingTools.MAX_BILLS + ", but was " + count);
        }
        return this.billing.lastBills(customerId, count)
            .stream()
            .map(bill -> new BillHeader(bill.billId(), bill.period(), bill.amountDue(), bill.dueDate(), bill.status()))
            .toList();
    }

    @Effect(SideEffect.READS_ONLY)
    @Tool(description = "Get the charge lines of one bill of the customer on the line, by its bill id.")
    public Bill bill(@ToolParam(description = "The bill id, a five-digit number such as 90311") int billId,
            ToolContext context) {
        int customerId = (Integer) context.getContext().get(BillingTools.CUSTOMER_ID);
        log.info("TOOL bill(billId={}) for customer {}", billId, customerId);
        return this.billing.billById(billId)
            .filter(owned -> owned.customerId() == customerId)
            .map(OwnedBill::bill)
            .orElseThrow(() -> new ToolRefusal("This customer has no bill with id " + billId));
    }
}
