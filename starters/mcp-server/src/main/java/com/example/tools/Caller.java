package com.example.tools;

import org.springframework.ai.mcp.annotation.McpMeta;

/**
 * Who a request is for. A tools server has no conversation and no signed-in user, so the host
 * says it with every request, beside the arguments and not among them: a model writes
 * arguments, and it must not write this.
 *
 * This is a claim by the caller. Until the server checks who the caller is, anybody who can
 * reach the port can claim to be anybody.
 */
final class Caller {

    /** The entry in a request's _meta that holds the user. Rename it once, here, and tell every host. */
    static final String USER = "com.example/userId";

    private Caller() {
    }

    static String user(McpMeta meta) {
        Object value = meta.get(USER);
        if (value instanceof String user && !user.isBlank()) {
            return user;
        }
        // This is the host's mistake, not the model's. The sentence still goes to a model, so it gives nothing away.
        throw new Refusal("This request does not say which user it is for.");
    }

}
