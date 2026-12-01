package mobile.nimbus.billing;

import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Section 17. Sends what the outbox holds, oldest first, one message at a time: the row is locked,
 * the message is sent, the broker confirms it, the row is marked as sent, and the transaction
 * commits. If billing dies after the confirm and before the commit, the row is still unsent, and
 * the message goes out again: at least once. Every instance of billing runs this; a row that another
 * one has locked is passed over (SKIP LOCKED), so two relays do not send the same row at the same
 * time. Order is not promised, even with one relay: a row whose id was taken earlier can commit later.
 * And a confirm says that the broker has the message, not that a queue does: a message that no queue
 * is bound for is confirmed and dropped. The readers declare and bind their queues before they rely on this.
 */
@Component
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    /** One message as the broker gets it. The id is the outbox row's, so a reader can tell a second copy from a new message. */
    public record Message(long id, String topic, String body) {

        public String messageId() {
            return "billing-outbox-" + this.id;
        }

    }

    /** Sends one message and returns once the broker has confirmed it, or throws. */
    @FunctionalInterface
    public interface Sender {

        void send(Message message);

    }

    private final JdbcClient jdbc;

    private final TransactionTemplate oneMessage;

    private final Sender sender;

    public OutboxRelay(JdbcClient jdbc, PlatformTransactionManager transactions, Sender sender) {
        this.jdbc = jdbc;
        this.oneMessage = new TransactionTemplate(transactions);
        this.sender = sender;
    }

    /** Sends with a publisher confirm: the template waits until the broker says it has the message. */
    static Sender toTheBroker(RabbitTemplate rabbit, long confirmWithinMillis) {
        return message -> rabbit.invoke(operations -> {
            operations.convertAndSend(BillingApplication.EXCHANGE, message.topic(), message.body(), sent -> {
                sent.getMessageProperties().setMessageId(message.messageId());
                return sent;
            });
            operations.waitForConfirmsOrDie(confirmWithinMillis);
            return null;
        });
    }

    /** One pass: sends until nothing is left, or until the broker fails. Returns how many were sent. */
    @Scheduled(fixedDelayString = "${nimbus.billing.outbox.every}")
    public int pass() {
        int sent = 0;
        try {
            while (sendOne()) {
                sent++;
            }
        }
        catch (RuntimeException brokerFailed) {
            // The row was not marked, and its transaction rolled back. It waits for the next pass.
            Integer waiting = this.jdbc.sql("SELECT count(*) FROM bl_outbox WHERE sent_at IS NULL").query(Integer.class).single();
            log.warn("OUTBOX the broker did not confirm a message ({}); {} message(s) wait", brokerFailed.getClass().getSimpleName(), waiting);
        }
        if (sent > 0) {
            log.info("OUTBOX {} message(s) sent and confirmed", sent);
        }
        return sent;
    }

    private boolean sendOne() {
        Boolean one = this.oneMessage.execute(transaction -> {
            Optional<Message> next = this.jdbc.sql(
                    "SELECT id, topic, body FROM bl_outbox WHERE sent_at IS NULL ORDER BY id LIMIT 1 FOR UPDATE SKIP LOCKED")
                .query((row, n) -> new Message(row.getLong("id"), row.getString("topic"), row.getString("body")))
                .optional();
            if (next.isEmpty()) {
                return false;
            }
            this.sender.send(next.get());
            this.jdbc.sql("UPDATE bl_outbox SET sent_at = now() WHERE id = ?").param(next.get().id()).update();
            log.info("OUTBOX sent {} {} as {}", next.get().topic(), next.get().body(), next.get().messageId());
            return true;
        });
        return Boolean.TRUE.equals(one);
    }

}
