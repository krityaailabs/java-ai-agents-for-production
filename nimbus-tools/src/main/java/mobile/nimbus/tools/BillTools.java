package mobile.nimbus.tools;

import java.util.List;

import mobile.nimbus.tools.Billing.Bill;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.mcp.annotation.McpMeta;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpTool.McpAnnotations;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.stereotype.Component;

/**
 * The bill tools, written once for every assistant at Nimbus. The name, the description and
 * the parameters below are what each of those assistants shows to its model.
 */
@Component
public class BillTools {

    /** Billing keeps this many bills for a customer. */
    static final int MAX_BILLS = 3;

    private static final Logger log = LoggerFactory.getLogger(BillTools.class);

    private final Billing billing;

    public BillTools(Billing billing) {
        this.billing = billing;
    }

    @McpTool(name = "recentBills", title = "Recent bills",
            description = "List the most recent bills of the customer, with every charge line. "
                    + "Bills come back oldest first. Amounts are in Indian rupees.",
            generateOutputSchema = true,
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true,
                    openWorldHint = false))
    public List<Bill> recentBills(
            @McpToolParam(description = "How many bills, counting back from the newest. Billing keeps three. "
                    + "Use 1 for the latest bill only.") int count,
            McpMeta meta) {
        int customerId = Caller.customer(meta);
        log.info("TOOL recentBills(count={}) for customer {}", count, customerId);
        if (count < 1 || count > MAX_BILLS) {
            // The message goes back to the caller's model, so it says what would have been accepted.
            throw new Refusal("count must be between 1 and " + MAX_BILLS + ", but was " + count);
        }
        return this.billing.lastBills(customerId, count);
    }

}
