package mobile.nimbus.tools;

import org.springframework.ai.mcp.annotation.McpMeta;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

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

    /** Which host is calling: the name in its token. Over stdio there is no token, and the host is the parent process. */
    static String host() {
        Authentication token = SecurityContextHolder.getContext().getAuthentication();
        return token == null ? "the parent process" : token.getName();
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
