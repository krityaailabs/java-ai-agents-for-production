package com.example.tools;

import java.util.List;
import java.util.function.Supplier;

import com.example.tools.Orders.Order;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.mcp.annotation.McpMeta;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpTool.McpAnnotations;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.stereotype.Component;

/**
 * Two example tools. The name, the description and the parameters below are what every host
 * shows to its model, so they are an interface: change them through the contract, not in passing.
 */
@Component
public class OrderTools {

    private static final Logger log = LoggerFactory.getLogger(OrderTools.class);

    /** What a caller is told when a tool breaks. Nothing of the failure itself is in it. Hosts know this sentence. */
    static final String UNAVAILABLE = "This information cannot be fetched at the moment. Do not guess it.";

    private final Orders orders;

    public OrderTools(Orders orders) {
        this.orders = orders;
    }

    @McpTool(name = "openOrders", title = "Open orders",
            description = "List the orders of the user that are not shipped yet, with the number of items in each.",
            generateOutputSchema = true,
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true,
                    openWorldHint = false))
    public List<Order> openOrders(McpMeta meta) {
        String user = Caller.user(meta);
        log.info("TOOL openOrders() for user {}", user);
        return guarded("openOrders", () -> this.orders.of(user)).stream().filter(order -> order.status().equals("OPEN")).toList();
    }

    @McpTool(name = "order", title = "One order",
            description = "Get one order of the user by its id. Use this only when an order id is named.",
            generateOutputSchema = true,
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true,
                    openWorldHint = false))
    public Order order(@McpToolParam(description = "The order id, a letter, a dash and four digits, such as A-1001") String orderId,
            McpMeta meta) {
        String user = Caller.user(meta);
        log.info("TOOL order(orderId={}) for user {}", orderId, user);
        // An order of somebody else gets the same answer as an order that does not exist.
        return guarded("order", () -> this.orders.byId(orderId)).filter(order -> order.user().equals(user))
            .orElseThrow(() -> new Refusal("This user has no order with id " + orderId));
    }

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
