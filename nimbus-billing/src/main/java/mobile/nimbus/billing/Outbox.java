package mobile.nimbus.billing;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Section 17. Billing's messages, written as rows in billing's own database. A message is added in
 * the transaction of the change it is about: both are committed, or neither. The broker is not
 * asked here at all, so a broker that is down cannot lose a message, and a rolled-back change
 * cannot send one.
 */
@Component
public class Outbox {

    private final JdbcClient jdbc;

    public Outbox(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Adds a message. Only inside a transaction that is already open: a message on its own would be the old mistake. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void add(String topic, String body) {
        this.jdbc.sql("INSERT INTO bl_outbox (topic, body, created_at) VALUES (?, ?, now())").params(topic, body).update();
    }

}
