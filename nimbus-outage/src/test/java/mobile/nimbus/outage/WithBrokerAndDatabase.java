package mobile.nimbus.outage;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.function.BooleanSupplier;

import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.rabbitmq.RabbitMQContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * A real broker and a real database for the tests of this module, started once for all of
 * them. What these tests are about is what the broker does, so a mock would test nothing.
 * Each test class gets a worker of its own, which is stopped when the class is done: two
 * workers on one database would settle and tell each other's incidents.
 */
@DirtiesContext
abstract class WithBrokerAndDatabase {

    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
            DockerImageName.parse("pgvector/pgvector:0.8.1-pg17").asCompatibleSubstituteFor("postgres"));

    static final RabbitMQContainer RABBIT = new RabbitMQContainer(DockerImageName.parse("rabbitmq:4.2-management"));

    static {
        POSTGRES.start();
        RABBIT.start();
    }

    @DynamicPropertySource
    static void whereTheyAre(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.rabbitmq.host", RABBIT::getHost);
        registry.add("spring.rabbitmq.port", RABBIT::getAmqpPort);
        registry.add("spring.rabbitmq.username", RABBIT::getAdminUsername);
        registry.add("spring.rabbitmq.password", RABBIT::getAdminPassword);
        registry.add("spring.rabbitmq.virtual-host", () -> "/");
    }

    @Autowired
    RabbitTemplate rabbit;

    @Autowired
    JdbcClient jdbc;

    static String down(String eventId, String line, String tower) {
        return "{\"eventId\":\"%s\",\"line\":\"%s\",\"tower\":\"%s\",\"status\":\"DOWN\",\"seq\":1,\"at\":\"2026-11-12T09:14:00Z\"}"
            .formatted(eventId, line, tower);
    }

    /** Publishes as the feed does: bytes that say they are JSON. */
    void publish(String body) {
        this.rabbit.send(Broker.EXCHANGE, "line.test", MessageBuilder.withBody(body.getBytes(StandardCharsets.UTF_8))
            .setContentType("application/json")
            .build());
    }

    int count(String sql, Object... params) {
        return this.jdbc.sql(sql).params(params).query(Integer.class).single();
    }

    static void await(BooleanSupplier done) {
        long until = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while (!done.getAsBoolean()) {
            if (System.nanoTime() > until) {
                throw new AssertionError("still not true after 20 seconds");
            }
            try {
                Thread.sleep(50);
            }
            catch (InterruptedException interrupted) {
                throw new AssertionError(interrupted);
            }
        }
    }
}
