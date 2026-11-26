package mobile.nimbus.assistant.loop;

import mobile.nimbus.assistant.BillingClient;
import mobile.nimbus.assistant.assist.ToolRefusal;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** The customer's most recent bills. It reads, and changes nothing. This is the copy the assistant keeps itself. */
@Component
@ConditionalOnProperty(name = "nimbus.loop.tools", havingValue = "local", matchIfMissing = true)
public class RecentBillsTool implements Tool {

    static final int MAX_BILLS = 3;

    private final BillingClient billing;

    public RecentBillsTool(BillingClient billing) {
        this.billing = billing;
    }

    @Override
    public String name() {
        return "recentBills";
    }

    @Override
    public String description() {
        return "List the most recent bills of the customer who is asking, with every charge line, oldest first. "
                + "Billing keeps three bills. Amounts are in Indian rupees.";
    }

    @Override
    public String parameters() {
        return """
                {
                  "type": "object",
                  "properties": {
                    "count": {
                      "type": "integer",
                      "description": "How many bills, counting back from the newest: 1, 2 or 3"
                    }
                  },
                  "required": ["count"],
                  "additionalProperties": false
                }""";
    }

    @Override
    public String call(JsonNode arguments, int customerId) {
        int count = arguments.path("count").asInt(0);
        // The schema says 1 to 3 in words only. The check is ours.
        if (count < 1 || count > MAX_BILLS) {
            throw new ToolRefusal("count must be between 1 and " + MAX_BILLS + ", but was " + count);
        }
        return ModelWire.JSON.writeValueAsString(this.billing.lastBills(customerId, count));
    }
}
