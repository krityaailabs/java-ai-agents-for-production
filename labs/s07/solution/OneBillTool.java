package mobile.nimbus.assistant.loop;

import mobile.nimbus.assistant.BillingClient;
import mobile.nimbus.assistant.assist.ToolRefusal;
import tools.jackson.databind.JsonNode;

/** One bill of the customer who is asking, by its number. Not a Spring bean yet: see the lab. */
public class OneBillTool implements Tool {

    private final BillingClient billing;

    public OneBillTool(BillingClient billing) {
        this.billing = billing;
    }

    @Override
    public String name() {
        return "oneBill";
    }

    @Override
    public String description() {
        return "Get one bill of the customer who is asking, with every charge line, by its bill number. "
                + "Amounts are in Indian rupees.";
    }

    @Override
    public String parameters() {
        return """
                {
                  "type": "object",
                  "properties": {
                    "billId": {
                      "type": "integer",
                      "description": "The bill number, five digits, for example 90311"
                    }
                  },
                  "required": ["billId"],
                  "additionalProperties": false
                }""";
    }

    @Override
    public String call(JsonNode arguments, int customerId) {
        int billId = arguments.path("billId").asInt(0);
        return this.billing.billById(billId)
            // A bill of somebody else is treated exactly like a bill that does not exist.
            .filter(owned -> owned.customerId() == customerId)
            .map(owned -> ModelWire.JSON.writeValueAsString(owned.bill()))
            .orElseThrow(() -> new ToolRefusal("This customer has no bill with the number " + billId));
    }
}
