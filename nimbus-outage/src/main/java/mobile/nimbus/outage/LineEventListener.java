package mobile.nimbus.outage;

import java.time.Duration;

import io.github.resilience4j.core.IntervalFunction;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.support.AmqpHeaders;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.context.annotation.Profile;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.stereotype.Component;
import org.springframework.transaction.CannotCreateTransactionException;

/**
 * Where a message starts work. The container calls this method for each message of the queue.
 * When the method returns, the container tells the broker that the message is done, and the
 * broker deletes it. When the method throws, or the worker dies first, the broker keeps it.
 */
@Component
@Profile("!kafka & !jms")
class LineEventListener {

    private static final Logger log = LoggerFactory.getLogger(LineEventListener.class);

    private final LineEvents events;

    /** Section 17's retry, for the one failure that may turn out differently: the database was not there. */
    private final Retry patience;

    /**
     * For the lectures and the lab: the worker dies after it has acted on this event, before it says so.
     * Only a worker started with the profile lab: the property alone, set by mistake, does nothing.
     */
    private final String powerCutAfter;

    /**
     * For the lectures and the lab: how long the work for one event takes, in milliseconds, on top
     * of what it really does. It stands for a model call made for every event.
     */
    private final long workMillis;

    LineEventListener(LineEvents events, Environment environment,
            @Value("${nimbus.outage.lab.power-cut-after:}") String powerCutAfter,
            @Value("${nimbus.outage.lab.work-millis:0}") long workMillis,
            @Value("${nimbus.outage.retry.max-attempts:5}") int maxAttempts,
            @Value("${nimbus.outage.retry.first-wait:200ms}") Duration firstWait,
            @Value("${nimbus.outage.retry.max-wait:2s}") Duration maxWait) {
        this.events = events;
        this.patience = patience(maxAttempts, firstWait, maxWait);
        this.powerCutAfter = environment.matchesProfiles("lab") ? powerCutAfter : "";
        this.workMillis = workMillis;
    }

    @RabbitListener(queues = "${nimbus.outage.lines-queue}")
    void on(LineEvent event, @Header(AmqpHeaders.REDELIVERED) boolean redelivered) {
        if (redelivered) {
            log.info("OUTAGE {} is delivered again", event.eventId());
        }
        if (this.workMillis > 0) {
            pretendToWork();
        }
        // Asked again inside this delivery, after a wait: a database that was away for a moment. Any other failure
        // goes to the broker at once, and the delivery limit stops it there.
        this.patience.executeRunnable(() -> this.events.handle(event));
        if (event.eventId().equals(this.powerCutAfter)) {
            log.error("OUTAGE power cut after {}: the work is done and the broker has not been told", event.eventId());
            // Not an exit: nothing is closed and nothing is told. It is what a machine does that loses its power.
            Runtime.getRuntime().halt(1);
        }
    }

    static Retry patience(int maxAttempts, Duration firstWait, Duration maxWait) {
        RetryConfig config = RetryConfig.custom()
            // Attempts, the first one included.
            .maxAttempts(maxAttempts)
            // Each wait about twice the one before, at most maxWait, moved at random by up to half of itself.
            .intervalFunction(IntervalFunction.ofExponentialRandomBackoff(firstWait, 2.0, 0.5, maxWait))
            // The database could not be reached, or said "try again". Not a line number that does not fit: that would fail again.
            .retryExceptions(CannotCreateTransactionException.class, DataAccessResourceFailureException.class,
                    TransientDataAccessException.class)
            .build();
        Retry retry = Retry.of("line-event", config);
        retry.getEventPublisher()
            .onRetry(event -> log.warn("RETRY attempt {} failed ({}), the next one in {} ms", event.getNumberOfRetryAttempts(),
                    event.getLastThrowable().getClass().getSimpleName(), event.getWaitInterval().toMillis()));
        return retry;
    }

    private void pretendToWork() {
        try {
            Thread.sleep(this.workMillis);
        }
        catch (InterruptedException stopping) {
            // The container is stopping. The event is not acted on, and the broker keeps it.
            Thread.currentThread().interrupt();
            throw new IllegalStateException("stopped before the work was done", stopping);
        }
    }
}
