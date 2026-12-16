package mobile.nimbus.outage;

import java.time.Duration;

import io.github.resilience4j.retry.Retry;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Profile;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.support.converter.JacksonJsonMessageConverter;
import org.springframework.kafka.support.converter.RecordMessageConverter;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Component;
import org.springframework.util.backoff.FixedBackOff;

/**
 * The same worker on Kafka, with the profile kafka. What it does with an event is the same
 * code as on RabbitMQ. What differs is what the broker does: a topic keeps its events after
 * they are read, a partition is read by one consumer of a group at a time, and nothing on the
 * broker counts deliveries or has a dead-letter queue.
 */
@Component
@Profile("kafka")
class KafkaLineEvents {

    private static final Logger log = LoggerFactory.getLogger(KafkaLineEvents.class);

    static final String TOPIC = "network.line-events";

    private final LineEvents events;

    /** The same retry as on RabbitMQ: for the one failure that may turn out differently, the database was not there. */
    private final Retry patience;

    /** For the lectures: the consumer of this partition is slower than the others, as one always is somewhere. */
    private final int slowPartition;

    KafkaLineEvents(LineEvents events, @Value("${nimbus.outage.lab.slow-partition:-1}") int slowPartition,
            @Value("${nimbus.outage.retry.max-attempts:5}") int maxAttempts,
            @Value("${nimbus.outage.retry.first-wait:200ms}") Duration firstWait,
            @Value("${nimbus.outage.retry.max-wait:2s}") Duration maxWait) {
        this.events = events;
        this.slowPartition = slowPartition;
        this.patience = LineEventListener.patience(maxAttempts, firstWait, maxWait);
    }

    /** Three consumers: one for each partition of the topic. */
    @KafkaListener(topics = TOPIC, groupId = "${nimbus.outage.kafka.group:outage-worker}",
            concurrency = "${nimbus.outage.kafka.concurrency:3}")
    void on(@Payload LineEvent event, ConsumerRecord<String, String> record) {
        log.debug("OUTAGE {} from partition {} at offset {}", event.eventId(), record.partition(), record.offset());
        if (record.partition() == this.slowPartition) {
            pause(5);
        }
        this.patience.executeRunnable(() -> this.events.handle(event));
    }

    private static void pause(long millis) {
        try {
            Thread.sleep(millis);
        }
        catch (InterruptedException stopping) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("stopped before the work was done", stopping);
        }
    }

    /**
     * The worker's dead letters, with as many partitions as the topic it reads: the recoverer
     * writes a failed event into the partition of the same number.
     */
    @Bean
    static NewTopic deadLetterTopic() {
        return TopicBuilder.name(TOPIC + "-dlt").partitions(3).replicas(1).build();
    }

    /** The feed sends JSON as text. The listener asks for a LineEvent. */
    @Bean
    static RecordMessageConverter lineEventsAsJson() {
        return new JacksonJsonMessageConverter();
    }

    /**
     * Without this bean, an event that cannot be acted on is tried ten times and then written to
     * the log and passed over: the next one is read, and the failed one is gone from the work.
     * With it, the event is tried five times and then written to the topic of the same name
     * with -dlt at its end.
     */
    @Bean
    @ConditionalOnProperty(name = "nimbus.outage.kafka.dead-letters", havingValue = "true")
    static DefaultErrorHandler toTheDeadLetterTopic(KafkaTemplate<Object, Object> kafka) {
        return new DefaultErrorHandler(new DeadLetterPublishingRecoverer(kafka), new FixedBackOff(200L, 4L));
    }
}
