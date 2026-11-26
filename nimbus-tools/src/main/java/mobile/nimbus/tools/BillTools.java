package mobile.nimbus.tools;

import java.util.List;

import mobile.nimbus.tools.Billing.Bill;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;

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

    @Tool(description = "List the most recent bills of one customer, with every charge line. "
            + "Bills come back oldest first. Amounts are in Indian rupees.")
    public List<Bill> recentBills(
            @ToolParam(description = "The customer's number, four digits such as 1042") int customerId,
            @ToolParam(description = "How many bills, counting back from the newest. Billing keeps three. "
                    + "Use 1 for the latest bill only.") int count) {
        log.info("TOOL recentBills(customerId={}, count={})", customerId, count);
        if (count < 1 || count > MAX_BILLS) {
            // The message goes back to the caller's model, so it says what would have been accepted.
            throw new IllegalArgumentException("count must be between 1 and " + MAX_BILLS + ", but was " + count);
        }
        try {
            return this.billing.lastBills(customerId, count);
        }
        catch (RestClientException failed) {
            // The cause names our hosts and ports. It goes to our log, and the caller gets a sentence.
            log.error("TOOL recentBills could not reach billing: {}", failed.toString());
            throw new IllegalStateException("Billing cannot be reached at the moment. Try again later.");
        }
    }

}
