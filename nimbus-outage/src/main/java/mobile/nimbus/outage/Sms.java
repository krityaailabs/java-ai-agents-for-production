package mobile.nimbus.outage;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Text messages to customers. This worker does not talk to the SMS gateway: it writes each
 * message into a table, an outbox as in lecture 17.7, and a sender that is not part of this
 * course reads it. Such a sender sends at least once; it must give the gateway the row's id as
 * its idempotency key (lecture 17.10), or a text can reach a customer twice. What this worker
 * promises is one row for each text.
 */
@Component
class Sms {

    private final JdbcClient jdbc;

    Sms(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    void send(String line, String body) {
        this.jdbc.sql("INSERT INTO outage.sms_out (line, body) VALUES (?, ?)").param(line).param(body).update();
    }
}
