package mobile.nimbus.billing;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.rabbitmq.RabbitMQContainer;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

/**
 * Section 17: the relay against a real broker, with the sender that billing runs. A row is marked as sent only when
 * the broker said that it has the message. Without the wait for the confirm, the second test fails: the broker turns
 * the message away a moment after the send returned, and the row is marked as sent all the same.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = "nimbus.billing.outbox.every=1h")
class OutboxRelayOnTheBrokerTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer(
            DockerImageName.parse("pgvector/pgvector:0.8.1-pg17").asCompatibleSubstituteFor("postgres"))
        .withCopyFileToContainer(MountableFile.forHostPath("../db/init"), "/docker-entrypoint-initdb.d");

    @Container
    @ServiceConnection
    static RabbitMQContainer broker = new RabbitMQContainer(DockerImageName.parse("rabbitmq:4.2-management"));

    static final String QUEUE = "test.billing";

    @Autowired
    OutboxRelay relay;

    @Autowired
    AmqpAdmin admin;

    @Autowired
    RabbitTemplate rabbit;

    @Autowired
    JdbcClient jdbc;

    @BeforeEach
    void anExchangeWithAQueueAndAnEmptyOutbox() {
        this.admin.declareExchange(new TopicExchange(BillingApplication.EXCHANGE));
        this.admin.declareQueue(new Queue(QUEUE, false));
        this.admin.declareBinding(new Binding(QUEUE, Binding.DestinationType.QUEUE, BillingApplication.EXCHANGE, "#", null));
        this.admin.purgeQueue(QUEUE, false);
        this.jdbc.sql("DELETE FROM bl_outbox").update();
    }

    @Test
    void aMessageThatTheBrokerConfirmedIsMarkedAsSent() {
        long id = waiting("bill.credited", "{\"ref\":\"confirm-1\"}");

        assertThat(this.relay.pass()).isEqualTo(1);

        assertThat(sent(id)).isTrue();
        Message got = this.rabbit.receive(QUEUE, 5000);
        assertThat(got).isNotNull();
        assertThat(got.getMessageProperties().getMessageId()).isEqualTo("billing-outbox-" + id);
    }

    @Test
    void aMessageThatTheBrokerTurnedAwayStaysUnsentAndGoesOutLater() {
        long id = waiting("bill.credited", "{\"ref\":\"confirm-2\"}");
        // The broker has no such exchange: it takes the send, and then closes the channel instead of confirming.
        this.admin.deleteExchange(BillingApplication.EXCHANGE);

        assertThat(this.relay.pass()).isZero();
        assertThat(sent(id)).isFalse();

        // The exchange is back: the next pass sends it.
        theExchangeIsBack();
        assertThat(this.relay.pass()).isEqualTo(1);
        assertThat(sent(id)).isTrue();
        assertThat(this.rabbit.receive(QUEUE, 5000).getMessageProperties().getMessageId()).isEqualTo("billing-outbox-" + id);
    }

    private void theExchangeIsBack() {
        this.admin.declareExchange(new TopicExchange(BillingApplication.EXCHANGE));
        this.admin.declareBinding(BindingBuilder.bind(new Queue(QUEUE, false)).to(new TopicExchange(BillingApplication.EXCHANGE)).with("#"));
    }

    private long waiting(String topic, String body) {
        return this.jdbc.sql("INSERT INTO bl_outbox (topic, body, created_at) VALUES (?, ?, now()) RETURNING id")
            .params(topic, body)
            .query(Long.class)
            .single();
    }

    private boolean sent(long id) {
        return this.jdbc.sql("SELECT sent_at IS NOT NULL FROM bl_outbox WHERE id = ?").param(id).query(Boolean.class).single();
    }

}
