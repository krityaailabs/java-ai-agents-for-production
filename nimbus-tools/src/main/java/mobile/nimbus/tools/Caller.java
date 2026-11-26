package mobile.nimbus.tools;

import org.springframework.ai.mcp.annotation.McpMeta;

/**
 * Who a request is for. A tools server has no conversation and no signed-in customer, so the
 * host says it with every request, beside the arguments and not among them: a model writes
 * arguments, and it must not write this.
 */
final class Caller {

    /** The entry in a request's _meta that holds the customer's number. */
    static final String CUSTOMER = "mobile.nimbus/customerId";

    private Caller() {
    }

    static int customer(McpMeta meta) {
        Object value = meta.get(CUSTOMER);
        if (value instanceof Number number) {
            return number.intValue();
        }
        // This is the host's mistake, not the model's. The sentence still goes to a model, so it gives nothing away.
        throw new Refusal("This request does not say which customer it is for.");
    }

}
