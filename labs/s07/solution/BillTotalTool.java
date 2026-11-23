package mobile.nimbus.assistant.loop;

import java.math.BigDecimal;
import java.util.List;

import mobile.nimbus.assistant.BillingClient;
import mobile.nimbus.assistant.BillingClient.Bill;
import mobile.nimbus.assistant.assist.ToolRefusal;
import tools.jackson.databind.JsonNode;

/**
 * The total of the customer's most recent bills, added up here, from billing. The model
 * supplies only how many bills. It never supplies an amount, so it cannot put a number of
 * its own into a tool result.
 */
public class BillTotalTool implements Tool {

    private final BillingClient billing;

    public BillTotalTool(BillingClient billing) {
        this.billing = billing;
    }

    @Override
    public String name() {
        return "billTotal";
    }

    @Override
    public String description() {
        return "The total of the most recent bills of the customer who is asking, in Indian rupees. "
                + "Use this for every total; never add amounts yourself.";
    }

    @Override
    public String parameters() {
        return """
                {
                  "type": "object",
                  "properties": {
                    "count": {
                      "type": "integer",
                      "description": "How many bills to add up, counting back from the newest: 1, 2 or 3"
                    }
                  },
                  "required": ["count"],
                  "additionalProperties": false
                }""";
    }

    @Override
    public String call(JsonNode arguments, int customerId) {
        int count = arguments.path("count").asInt(0);
        if (count < 1 || count > 3) {
            throw new ToolRefusal("count must be between 1 and 3, but was " + count);
        }
        List<Bill> bills = this.billing.lastBills(customerId, count);
        BigDecimal total = bills.stream().map(Bill::amountDue).reduce(BigDecimal.ZERO, BigDecimal::add);
        return "{\"bills\": " + bills.size() + ", \"total\": " + total.toPlainString() + "}";
    }
}
