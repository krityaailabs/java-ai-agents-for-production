package com.example.tools;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.stereotype.Component;

/**
 * The backend this server speaks for. REPLACE THIS CLASS with a client of your own system.
 * Give that client a time limit: a tool that waits for ever holds a thread of every host.
 */
@Component
public class Orders {

    /** One order, as a tool returns it. */
    public record Order(String orderId, String user, String status, int items) {
    }

    private final Map<String, Order> orders = Map.of("A-1001", new Order("A-1001", "ada", "SHIPPED", 2), "A-1002",
            new Order("A-1002", "ada", "OPEN", 1), "B-2001", new Order("B-2001", "ben", "OPEN", 5));

    public Optional<Order> byId(String orderId) {
        return Optional.ofNullable(this.orders.get(orderId));
    }

    public List<Order> of(String user) {
        return this.orders.values().stream().filter(order -> order.user().equals(user)).sorted((a, b) -> a.orderId().compareTo(b.orderId())).toList();
    }

}
