package mobile.nimbus.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.AmqpConnectException;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.IllegalTransactionStateException;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

/**
 * Section 17: billing's outbox and its relay, against PostgreSQL. The broker is a sender that the
 * test plays: it can fail, and it can fail after the broker has the message. The relay's own
 * schedule is set to an hour, so that each test runs the passes it means to.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "nimbus.billing.outbox.every=1h")
class OutboxTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer(
            DockerImageName.parse("pgvector/pgvector:0.8.1-pg17").asCompatibleSubstituteFor("postgres"))
        .withCopyFileToContainer(MountableFile.forHostPath("../db/init"), "/docker-entrypoint-initdb.d");

    @MockitoBean
    RabbitTemplate rabbit;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    Outbox outbox;

    @Value("${local.server.port}")
    int port;

    /** Every message the broker confirmed, in order. */
    final List<OutboxRelay.Message> confirmed = new CopyOnWriteArrayList<>();

    /** How many sends fail before the broker answers again. */
    final AtomicInteger brokerDownFor = new AtomicInteger();

    /** How many sends reach the broker and then fail before the relay hears the confirm. */
    final AtomicInteger confirmLostFor = new AtomicInteger();

    @Autowired
    javax.sql.DataSource dataSource;

    /** A relay of its own for each instance of billing that a test plays, sending to the broker that the test plays. */
    OutboxRelay relay() {
        return new OutboxRelay(this.jdbc, new org.springframework.jdbc.datasource.DataSourceTransactionManager(this.dataSource), message -> {
            if (this.brokerDownFor.getAndUpdate(n -> Math.max(0, n - 1)) > 0) {
                throw new AmqpConnectException(new java.net.ConnectException("Connection refused"));
            }
            this.confirmed.add(message);
            if (this.confirmLostFor.getAndUpdate(n -> Math.max(0, n - 1)) > 0) {
                throw new org.springframework.amqp.AmqpTimeoutException("The confirm did not arrive in time");
            }
        });
    }

    @BeforeEach
    void anEmptyOutbox() {
        this.jdbc.sql("DELETE FROM bl_outbox").update();
    }

    /** Section 22: a write to billing needs the tools server's token. These tests send one. */
    @org.springframework.test.context.DynamicPropertySource
    static void billingReadsTheKeyOfTheTests(org.springframework.test.context.DynamicPropertyRegistry registry) {
        TestTokens.trustedBy(registry);
    }

    HttpResponse<String> credit(int bill, String json) throws Exception {
        return HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://localhost:" + this.port + "/bills/" + bill + "/credits"))
            .header("Content-Type", "application/json")
            .header("Authorization", "Bearer " + TestTokens.of("tools-server", "billing:credit"))
            .POST(HttpRequest.BodyPublishers.ofString(json))
            .build(), HttpResponse.BodyHandlers.ofString());
    }

    int unsent() {
        return this.jdbc.sql("SELECT count(*) FROM bl_outbox WHERE sent_at IS NULL").query(Integer.class).single();
    }

    @Test
    void aCreditLeavesItsMessageInTheOutboxAndTheRelaySendsItOnce() throws Exception {
        var written = credit(90311, "{\"lnNo\":3,\"amt\":16100,\"rsn\":\"Never ordered\",\"crtBy\":\"a test\",\"ref\":\"o-1\"}");
        assertThat(written.statusCode()).isEqualTo(201);
        assertThat(unsent()).isEqualTo(1);

        assertThat(relay().pass()).isEqualTo(1);
        assertThat(relay().pass()).isZero();

        assertThat(this.confirmed).singleElement().satisfies(message -> {
            assertThat(message.topic()).isEqualTo("bill.credited");
            assertThat(message.body()).startsWith("{\"blId\":90311,\"adjId\":");
        });
        assertThat(unsent()).isZero();
    }

    @Test
    void whileTheBrokerIsDownTheCreditIsWrittenAndItsMessageWaitsAndThenGoesOut() throws Exception {
        this.brokerDownFor.set(3);
        var written = credit(90214, "{\"lnNo\":1,\"amt\":100,\"rsn\":\"Goodwill\",\"crtBy\":\"a test\",\"ref\":\"o-2\"}");
        OutboxRelay relay = relay();

        // The customer's credit does not wait for the broker.
        assertThat(written.statusCode()).isEqualTo(201);
        for (int pass = 0; pass < 3; pass++) {
            assertThat(relay.pass()).isZero();
            assertThat(unsent()).isEqualTo(1);
        }
        assertThat(relay.pass()).isEqualTo(1);

        assertThat(this.confirmed).hasSize(1);
        assertThat(unsent()).isZero();
    }

    @Test
    void aMessageThatTheBrokerTookWhileItsConfirmWasLostGoesOutAgainUnderTheSameId() {
        new org.springframework.transaction.support.TransactionTemplate(new org.springframework.jdbc.datasource.DataSourceTransactionManager(this.dataSource))
            .executeWithoutResult(transaction -> this.outbox.add("bill.credited", "{\"blId\":90215,\"adjId\":1}"));
        this.confirmLostFor.set(1);
        OutboxRelay relay = relay();

        relay.pass();
        relay.pass();

        // Twice at the broker, under one id: at least once, not exactly once. A reader keeps the ids it has handled.
        assertThat(this.confirmed).hasSize(2);
        assertThat(this.confirmed.get(0).messageId()).isEqualTo(this.confirmed.get(1).messageId());
        assertThat(unsent()).isZero();
    }

    @Test
    void twoRelaysAtTheSameMomentSendEveryMessageAndNoneOfThemTwice() throws Exception {
        var add = new org.springframework.transaction.support.TransactionTemplate(
                new org.springframework.jdbc.datasource.DataSourceTransactionManager(this.dataSource));
        for (int n = 0; n < 40; n++) {
            int adjId = n;
            add.executeWithoutResult(transaction -> this.outbox.add("bill.credited", "{\"blId\":90215,\"adjId\":" + adjId + "}"));
        }
        var together = new CountDownLatch(1);
        try (ExecutorService instances = Executors.newFixedThreadPool(2)) {
            for (int i = 0; i < 2; i++) {
                OutboxRelay relay = relay();
                instances.submit(() -> {
                    together.await();
                    return relay.pass();
                });
            }
            together.countDown();
        }

        assertThat(this.confirmed).hasSize(40);
        assertThat(this.confirmed.stream().map(OutboxRelay.Message::messageId)).doesNotHaveDuplicates();
    }

    @Test
    void aMessageCannotBeAddedOutsideTheTransactionOfItsChange() {
        assertThatThrownBy(() -> this.outbox.add("bill.credited", "{}")).isInstanceOf(IllegalTransactionStateException.class);
    }

    @Test
    void aCreditThatIsRefusedLeavesNoMessage() throws Exception {
        assertThat(credit(90105, "{\"lnNo\":1,\"amt\":49901,\"rsn\":\"x\",\"crtBy\":\"a test\",\"ref\":\"o-3\"}").statusCode())
            .isEqualTo(422);

        assertThat(this.jdbc.sql("SELECT count(*) FROM bl_outbox").query(Integer.class).single()).isZero();
    }

}
