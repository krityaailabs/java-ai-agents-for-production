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

    /** The entry in a request's _meta that names the person who approved what the request changes. */
    static final String APPROVED_BY = "mobile.nimbus/approvedBy";

    /**
     * Who approved this request. The host says it, as it says the customer, and the server cannot
     * check either. What the server can do is refuse a change that names nobody, and write the name down.
     */
    static String approver(McpMeta meta) {
        if (meta.get(APPROVED_BY) instanceof String name && !name.isBlank() && name.length() <= 60) {
            return name.strip();
        }
        throw new Refusal("This request does not say who approved it.");
    }

    /** The entry in a request's _meta that holds the host's own name for the change it asks for. */
    static final String REFERENCE = "mobile.nimbus/reference";

    /**
     * The host's name for this change. A host that got no answer asks again under the same name,
     * and billing then writes nothing a second time. A change without a name cannot be asked for twice safely.
     */
    static String reference(McpMeta meta) {
        if (meta.get(REFERENCE) instanceof String name && !name.isBlank() && name.length() <= 64) {
            return name.strip();
        }
        throw new Refusal("This request has no reference of its own.");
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
