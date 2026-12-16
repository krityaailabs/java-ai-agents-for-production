package mobile.nimbus.outage;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.CannotCreateTransactionException;

/**
 * The Kafka and the JMS listener wait out a database that is away for a moment, as the RabbitMQ listener does. When
 * the listener method returns, nothing goes to the dead letters: only a method that throws sends the message there.
 */
class ListenersRetryTest {

    private static final LineEvent EVENT = new LineEvent("e-1", "+919800000001", "tower-7", "DOWN", 1, Instant.parse("2026-11-27T04:00:00Z"));

    /** A handler whose first call fails with a transient database error, and whose second one works. */
    private static LineEvents failsOnce() {
        LineEvents events = mock(LineEvents.class);
        when(events.handle(any())).thenThrow(new CannotCreateTransactionException("the database is not there")).thenReturn(true);
        return events;
    }

    @Test
    void theKafkaListenerAsksAgainWhenTheDatabaseWasAwayForAMoment() {
        LineEvents events = failsOnce();
        var listener = new KafkaLineEvents(events, -1, 5, Duration.ofMillis(10), Duration.ofMillis(50));

        listener.on(EVENT, new ConsumerRecord<>("network.line-events", 0, 0L, "k", "v"));

        verify(events, times(2)).handle(EVENT);
    }

    @Test
    void theJmsListenerAsksAgainWhenTheDatabaseWasAwayForAMoment() {
        LineEvents events = failsOnce();
        var listener = new JmsLineEvents(events, 5, Duration.ofMillis(10), Duration.ofMillis(50));

        listener.on("{\"eventId\":\"e-1\",\"line\":\"+919800000001\",\"tower\":\"tower-7\",\"status\":\"DOWN\",\"seq\":1,"
                + "\"at\":\"2026-11-27T04:00:00Z\"}", 1);

        verify(events, times(2)).handle(any());
    }

}
