package mobile.nimbus.outage;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

import com.rabbitmq.client.Channel;
import com.rabbitmq.client.Connection;
import com.rabbitmq.client.ConnectionFactory;
import com.rabbitmq.client.GetResponse;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
class PoisonTest extends WithBrokerAndDatabase {

    static final String DEAD = "outage.lines.dead";

    /** Takes dead letters until the one with these words is found, and returns why it died. */
    private Map<String, Object> deadLetterWith(String words) {
        var found = new HashMap<String, Object>();
        await(() -> {
            Message dead = this.rabbit.receive(DEAD, 200);
            if (dead == null || !new String(dead.getBody(), StandardCharsets.UTF_8).contains(words)) {
                return false;
            }
            found.putAll(dead.getMessageProperties().getHeaders());
            return true;
        });
        return found;
    }

    @Test
    void anEventThatIsNotJsonIsADeadLetterAtOnceAndNotLost() {
        publish("line down T-4117 #1 (poison test)");

        assertThat(deadLetterWith("(poison test)")).containsEntry("x-first-death-reason", "rejected");
    }

    @Test
    void anEventThatFailsEveryTimeIsADeadLetterAfterTheLimitAndTheOthersGoOn() {
        publish(down("p1-1", "+915550000101 (second SIM of the same customer)", "T-4117"));
        publish(down("p1-2", "+915550000102", "T-4117"));

        Map<String, Object> why = deadLetterWith("p1-1");

        assertThat(why).containsEntry("x-first-death-reason", "delivery_limit");
        await(() -> count("SELECT count(*) FROM outage.sms_out WHERE line = ?", "+915550000102") == 1);
        // Nothing of the event that failed is left behind: not a text message, and not the note that it was acted on.
        assertThat(count("SELECT count(*) FROM outage.seen_event WHERE event_id = 'p1-1'")).isZero();
    }

    /**
     * A consumer that dies with a message it has not acknowledged: the broker hands the message out
     * again, and counts that delivery. A worker that crashes on one event ends with it as a dead letter.
     */
    @Test
    void aConsumerThatDiesWithTheMessageCountsTowardTheLimit() throws Exception {
        new RabbitAdmin(this.rabbit).declareQueue(QueueBuilder.durable("outage.crash-test").quorum().deliveryLimit(2)
            .deadLetterExchange(Broker.DEAD_EXCHANGE).build());
        this.rabbit.send("", "outage.crash-test", new Message("crash test".getBytes(StandardCharsets.UTF_8)));

        int deliveries = 0;
        // A connection of the client library itself: Spring's cached channels are not closed by close().
        var factory = new ConnectionFactory();
        factory.setHost(RABBIT.getHost());
        factory.setPort(RABBIT.getAmqpPort());
        factory.setUsername(RABBIT.getAdminUsername());
        factory.setPassword(RABBIT.getAdminPassword());
        try (Connection connection = factory.newConnection()) {
            for (int round = 0; round < 10; round++) {
                Channel channel = connection.createChannel();
                GetResponse got = null;
                for (int wait = 0; wait < 20 && got == null; wait++) {
                    got = channel.basicGet("outage.crash-test", false);
                    if (got == null) {
                        Thread.sleep(50);
                    }
                }
                if (got == null) {
                    break;
                }
                deliveries++;
                // Closed without an acknowledgement, as a process that dies closes it.
                channel.close();
            }
        }

        assertThat(deliveries).isEqualTo(3);
        assertThat(deadLetterWith("crash test")).containsEntry("x-first-death-reason", "delivery_limit");
    }
}
