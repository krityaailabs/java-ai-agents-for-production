package mobile.nimbus.tools;

import java.math.BigDecimal;
import java.util.List;
import java.util.function.Supplier;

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
        return guarded("recentBills", () -> this.billing.lastBills(customerId, count));
    }

    /** What a customer owes on the newest bill. No charge lines: most questions do not need them. */
    public record AmountDue(int billId, String period, BigDecimal amountDue, String dueDate, String status) {
    }

    @McpTool(name = "amountDue", title = "Amount due",
            description = "Get what the customer owes on the newest bill: the amount in Indian rupees, the due date "
                    + "and whether the bill is paid. It returns no charge lines.",
            generateOutputSchema = true,
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true,
                    openWorldHint = false))
    public AmountDue amountDue(McpMeta meta) {
        int customerId = Caller.customer(meta);
        log.info("TOOL amountDue() for customer {}", customerId);
        List<Bill> newest = guarded("amountDue", () -> this.billing.lastBills(customerId, 1));
        if (newest.isEmpty()) {
            // An empty result would leave the model to guess. A sentence tells it what is the case.
            throw new Refusal("This customer has no bill.");
        }
        Bill bill = newest.getFirst();
        return new AmountDue(bill.billId(), bill.period(), bill.amountDue(), bill.dueDate(), bill.status());
    }

    @McpTool(name = "bill", title = "One bill",
            description = "Get one bill of the customer with every charge line, by its bill id. "
                    + "Use this only when a bill id is named.",
            generateOutputSchema = true,
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true,
                    openWorldHint = false))
    public Bill bill(@McpToolParam(description = "The bill id, a five-digit number such as 90311") int billId,
            McpMeta meta) {
        int customerId = Caller.customer(meta);
        log.info("TOOL bill(billId={}) for customer {}", billId, customerId);
        // A bill of somebody else gets the same answer as a bill that does not exist.
        return guarded("bill", () -> this.billing.billById(billId))
            .filter(owned -> owned.customerId() == customerId)
            .map(Billing.OwnedBill::bill)
            .orElseThrow(() -> new Refusal("This customer has no bill with id " + billId));
    }

    @McpTool(name = "unpaidBills", title = "Unpaid bills",
            description = "List the bills of the customer that are not paid, oldest first, with every charge line. "
                    + "The list is empty when nothing is owed. Amounts are in Indian rupees.",
            generateOutputSchema = true,
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true,
                    openWorldHint = false))
    public List<Bill> unpaidBills(McpMeta meta) {
        int customerId = Caller.customer(meta);
        log.info("TOOL unpaidBills() for customer {}", customerId);
        // An empty list is an answer here, not a refusal: "nothing is owed" is what the caller wants to know.
        return guarded("unpaidBills", () -> this.billing.lastBills(customerId, MAX_BILLS)).stream()
            .filter(bill -> bill.status().equals("UNPAID"))
            .toList();
    }

    /** What a caller is told when a tool breaks. Nothing of the failure itself is in it. */
    static final String UNAVAILABLE = "This information cannot be fetched at the moment. Do not guess it.";

    /**
     * Runs the part of a tool that can fail for reasons the caller must not read: a backend that
     * is down, a time limit, a bug of ours. The cause goes to our log. The caller gets a sentence.
     */
    private <T> T guarded(String tool, Supplier<T> work) {
        try {
            return work.get();
        }
        catch (RuntimeException failed) {
            log.error("TOOL {} failed", tool, failed);
            throw new Refusal(UNAVAILABLE);
        }
    }

}
