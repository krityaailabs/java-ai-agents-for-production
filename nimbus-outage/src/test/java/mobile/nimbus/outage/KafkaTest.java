package mobile.nimbus.outage;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.kafka.KafkaContainer;

/**
 * The worker on Kafka. Every line goes down and comes back, and the worker does not compare the
 * events' numbers: only the broker's order can keep a line's events in order.
 */
@SpringBootTest(properties = "nimbus.outage.keep-order=false")
@ActiveProfiles("kafka")
class KafkaTest extends WithBrokerAndDatabase {

    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.4.0");

    static {
        KAFKA.start();
    }

    @DynamicPropertySource
    static void whereKafkaIs(DynamicPropertyRegistry registry) {
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
    }

    /** The network team declares the topic. In this test, the test does. */
    @TestConfiguration
    static class Topic {

        @Bean
        NewTopic lineEventsTopic() {
            return TopicBuilder.name(KafkaLineEvents.TOPIC).partitions(3).replicas(1).build();
        }
    }

    @Autowired
    KafkaTemplate<String, String> kafka;

    private static String event(String id, String line, String status, int seq) {
        return "{\"eventId\":\"%s\",\"line\":\"%s\",\"tower\":\"T-7001\",\"status\":\"%s\",\"seq\":%d,\"at\":\"2026-11-12T09:14:00Z\"}"
            .formatted(id, line, status, seq);
    }

    @Test
    void withTheLineAsKeyEveryLineEndsUpAlthoughThreeConsumersRead() throws Exception {
        for (int n = 1; n <= 300; n++) {
            String line = "+9155570%05d".formatted(n);
            this.kafka.send(KafkaLineEvents.TOPIC, line, event("k-" + n + "-D", line, "DOWN", 1));
            this.kafka.send(KafkaLineEvents.TOPIC, line, event("k-" + n + "-U", line, "UP", 2));
        }
        this.kafka.flush();

        await(() -> count("SELECT count(*) FROM outage.seen_event WHERE event_id LIKE 'k-%'") == 600);
        assertThat(count("SELECT count(*) FROM outage.line_state WHERE line LIKE '+9155570%' AND status = 'UP'")).isEqualTo(300);
    }

    /** What a group that is moved back reads: the same records again. The note of each event makes that harmless. */
    @Test
    void aRecordThatIsReadAgainIsOneTextMessageAndThatIdWithOtherContentChangesNothing() {
        String line = "+915557088888";
        this.kafka.send(KafkaLineEvents.TOPIC, line, event("kr-1", line, "DOWN", 1));
        this.kafka.send(KafkaLineEvents.TOPIC, line, event("kr-1", line, "DOWN", 1));

        await(() -> count("SELECT count(*) FROM outage.sms_out WHERE line = ?", line) == 1);
        await(() -> count("SELECT count(*) FROM outage.incident WHERE tower = 'T-7001' AND state = 'NOTIFIED'") >= 1);
        assertThat(count("SELECT count(*) FROM outage.sms_out WHERE line = ?", line)).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM outage.seen_event WHERE event_id = 'kr-1'")).isEqualTo(1);
        // The text and the incident are one either way, because a line joins its tower's incident once. What only the note
        // keeps out is the same id with other content: this class does not compare the events' numbers, so nothing else would.
        // The event after it is of another line, with the same key so that the same consumer reads it next.
        this.kafka.send(KafkaLineEvents.TOPIC, line, event("kr-1", line, "DOWN", 2));
        this.kafka.send(KafkaLineEvents.TOPIC, line, event("kr-2", "+915557088889", "DOWN", 1));
        await(() -> count("SELECT count(*) FROM outage.seen_event WHERE event_id = 'kr-2'") == 1);
        assertThat(count("SELECT seq FROM outage.line_state WHERE line = ?", line)).isEqualTo(1);
    }

    @Test
    void anEventThatIsNotJsonGoesToTheDeadLetterTopicAndTheNextIsRead() {
        this.kafka.send(KafkaLineEvents.TOPIC, "+915557099999", "line down T-7001 (kafka poison test)");
        this.kafka.send(KafkaLineEvents.TOPIC, "+915557099999",
                event("kp-1", "+915557099998", "DOWN", 1));

        await(() -> count("SELECT count(*) FROM outage.seen_event WHERE event_id = 'kp-1'") == 1);
        List<ConsumerRecord<String, String>> dead = readAll(KafkaLineEvents.TOPIC + "-dlt");
        assertThat(dead).anySatisfy(record -> {
            assertThat(record.value()).isEqualTo("line down T-7001 (kafka poison test)");
            assertThat(record.headers().lastHeader("kafka_dlt-original-topic").value()).asString().isEqualTo(KafkaLineEvents.TOPIC);
        });
    }

    private static List<ConsumerRecord<String, String>> readAll(String topic) {
        var found = new ArrayList<ConsumerRecord<String, String>>();
        try (var consumer = new KafkaConsumer<String, String>(Map.of(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
                KAFKA.getBootstrapServers(), ConsumerConfig.GROUP_ID_CONFIG, "test-reader-" + System.nanoTime(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest"), new StringDeserializer(), new StringDeserializer())) {
            consumer.subscribe(List.of(topic));
            await(() -> {
                consumer.poll(Duration.ofMillis(500)).forEach(found::add);
                return !found.isEmpty();
            });
        }
        return found;
    }
}
