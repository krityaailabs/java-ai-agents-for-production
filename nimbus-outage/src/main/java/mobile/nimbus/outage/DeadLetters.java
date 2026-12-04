package mobile.nimbus.outage;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;

import com.rabbitmq.client.GetResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The events this worker could not act on. A queue is a poor place to look at anything: to see
 * a message you have to take it. So the dead letters are moved into a table, where a person can
 * count them, read them and decide. From the table, the ones worth another try go back to the
 * worker's own queue.
 */
@Component
class DeadLetters {

    private static final Logger log = LoggerFactory.getLogger(DeadLetters.class);

    /** One line of the summary: why, how many, and one of them to read. */
    record Group(String reason, String state, int events, String example) {
    }

    private final RabbitTemplate rabbit;

    private final JdbcClient jdbc;

    private final String queue;

    /** One transaction for each dead letter that is sent back. */
    private final TransactionTemplate oneRow;

    private record Row(long id, String body) {
    }

    DeadLetters(RabbitTemplate rabbit, JdbcClient jdbc, PlatformTransactionManager transactions,
            @Value("${nimbus.outage.lines-queue}") String queue) {
        this.rabbit = rabbit;
        this.jdbc = jdbc;
        this.queue = queue;
        this.oneRow = new TransactionTemplate(transactions);
    }

    /**
     * Moves what is in the dead-letter queue into the table. A message is taken from the queue
     * only after its row is written, so a crash in between leaves it in the queue, and the next
     * drain finds its row already there.
     *
     * @return how many messages were taken from the queue
     */
    int drain() {
        int moved = 0;
        while (takeOne()) {
            moved++;
        }
        log.info("OUTAGE {} dead letters moved into the table", moved);
        return moved;
    }

    /**
     * Takes one message without telling the broker that it is done, writes its row, and only then
     * says so. When the row cannot be written, the message is given back at once: the channel goes
     * back to a cache, and a message it still held would be out of reach until the channel closed.
     */
    private boolean takeOne() {
        return Boolean.TRUE.equals(this.rabbit.execute(channel -> {
            GetResponse dead = channel.basicGet(this.queue + ".dead", false);
            if (dead == null) {
                return false;
            }
            long tag = dead.getEnvelope().getDeliveryTag();
            try {
                Object reason = dead.getProps().getHeaders().get("x-last-death-reason");
                store(dead.getBody(), String.valueOf(reason));
            }
            catch (RuntimeException failed) {
                channel.basicNack(tag, false, true);
                throw failed;
            }
            channel.basicAck(tag, false);
            return true;
        }));
    }

    private void store(byte[] bytes, String reason) {
        String body = new String(bytes, StandardCharsets.UTF_8);
        // The same message is the same row: the hash is of its bytes. A death counts only once the row
        // was sent back; a row still parked was written by a drain that died before it acknowledged.
        this.jdbc.sql("""
                INSERT INTO outage.dead_letter (body_hash, body, reason) VALUES (?, ?, ?)
                ON CONFLICT (body_hash) DO UPDATE SET state = 'PARKED', reason = EXCLUDED.reason, died_at = now(),
                    deaths = outage.dead_letter.deaths + CASE WHEN outage.dead_letter.state = 'REPLAYED' THEN 1 ELSE 0 END""")
            .param(hash(bytes))
            .param(body)
            .param(reason)
            .update();
    }

    List<Group> summary() {
        return this.jdbc.sql("""
                SELECT reason, state, count(*) AS events, min(body) AS example FROM outage.dead_letter
                GROUP BY reason, state ORDER BY reason, state""").query(Group.class).list();
    }

    /**
     * Sends dead letters back to this worker's queue, and to no other queue: the feed's exchange
     * may have other readers, and they never lost these events. Only an event that has died
     * once goes back. One that has died after a second try stays for a person.
     *
     * @param reason which dead letters, by the broker's reason: rejected or delivery_limit
     */
    int replay(String reason) {
        int sent = 0;
        while (sendBackOne(reason)) {
            sent++;
        }
        log.info("OUTAGE {} dead letters with reason {} sent back to {}", sent, reason, this.queue);
        return sent;
    }

    /**
     * The relay of lecture 17.7: in one transaction, lock one row that no other replay holds, send
     * it, wait for the broker's confirm, mark it, commit. Two replays at the same moment skip each
     * other's rows, so no row is sent by both. A crash after the confirm and before the commit sends
     * that one again: harmless for an event, whose note the worker keeps; a text that is not JSON
     * dies a second time, and then stays here for a person.
     */
    private boolean sendBackOne(String reason) {
        return Boolean.TRUE.equals(this.oneRow.execute(transaction -> {
            Optional<Row> next = this.jdbc.sql("""
                    SELECT id, body FROM outage.dead_letter WHERE state = 'PARKED' AND deaths = 1 AND reason = ?
                    ORDER BY id LIMIT 1 FOR UPDATE SKIP LOCKED""")
                .param(reason)
                .query(Row.class)
                .optional();
            if (next.isEmpty()) {
                return false;
            }
            // The empty exchange delivers to the queue whose name is the routing key. The broker confirms it before we go on.
            this.rabbit.invoke(channel -> {
                channel.send("", this.queue, MessageBuilder.withBody(next.get().body().getBytes(StandardCharsets.UTF_8))
                    .setContentType("application/json")
                    .setDeliveryMode(MessageDeliveryMode.PERSISTENT)
                    .build());
                channel.waitForConfirmsOrDie(10_000);
                return null;
            });
            this.jdbc.sql("UPDATE outage.dead_letter SET state = 'REPLAYED' WHERE id = ?").param(next.get().id()).update();
            return true;
        }));
    }

    private static String hash(byte[] body) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body));
        }
        catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
