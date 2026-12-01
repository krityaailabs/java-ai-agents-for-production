package mobile.nimbus.assistant.credit;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import io.github.resilience4j.core.IntervalFunction;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryConfig;
import mobile.nimbus.assistant.assist.ToolRefusal;
import mobile.nimbus.assistant.credit.Credits.Credit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

/**
 * The desk's writer, with patience (section 17). When nobody knows whether billing took a credit,
 * or the tools server says that it did not start the write, the desk asks again after a wait,
 * under the same reference. Billing writes a reference once, so asking again is safe. A no is an
 * answer, and is never asked again.
 */
@Primary
@Component
public class PatientWriter implements CreditWriter {

    private static final Logger log = LoggerFactory.getLogger(PatientWriter.class);

    private final CreditWriter writer;

    private final Retry retry;

    @Autowired
    public PatientWriter(DeskWriter writer, @Value("${nimbus.credits.retry.max-attempts}") int maxAttempts,
            @Value("${nimbus.credits.retry.first-wait}") Duration firstWait,
            @Value("${nimbus.credits.retry.max-wait}") Duration maxWait) {
        this((CreditWriter) writer, maxAttempts, firstWait, maxWait);
    }

    PatientWriter(CreditWriter writer, int maxAttempts, Duration firstWait, Duration maxWait) {
        this.writer = writer;
        RetryConfig config = RetryConfig.custom()
            // Attempts, the first one included.
            .maxAttempts(maxAttempts)
            // Each wait about twice the one before, at most maxWait, and moved at random by up to half of itself, so
            // that callers who failed at the same moment do not all ask again at the same moment.
            .intervalFunction(IntervalFunction.ofExponentialRandomBackoff(firstWait, 2.0, 0.5, maxWait))
            // Asked again: an outcome that nobody knows, and a write that was not started. Nothing else.
            .retryExceptions(DeskWriter.OutcomeUnknown.class, DeskWriter.NotStarted.class)
            // A no from the tools server is an answer. It would say no again.
            .ignoreExceptions(ToolRefusal.class)
            .build();
        this.retry = Retry.of("credit-write", config);
        this.retry.getEventPublisher()
            .onRetry(event -> log.warn("RETRY attempt {} failed ({}), the next one in {} ms", event.getNumberOfRetryAttempts(),
                    event.getLastThrowable().getClass().getSimpleName(), event.getWaitInterval().toMillis()));
    }

    @Override
    public void write(Credit credit) {
        patiently(credit, () -> this.writer.write(credit));
    }

    /**
     * One step of the desk, with patience. An attempt whose outcome is not known makes the whole step not known,
     * whatever a later attempt says: "not started" is true of that later attempt only.
     */
    private void patiently(Credit credit, Runnable step) {
        AtomicInteger attempt = new AtomicInteger();
        AtomicBoolean unknown = new AtomicBoolean();
        try {
            this.retry.executeRunnable(() -> {
                int now = attempt.incrementAndGet();
                if (now > 1) {
                    // The same credit, the same reference: billing answers a second try with the credit it has.
                    log.info("CREDIT {} attempt {}, reference {}", credit.reference(), now, credit.reference());
                }
                try {
                    step.run();
                }
                catch (DeskWriter.OutcomeUnknown notKnown) {
                    unknown.set(true);
                    throw notKnown;
                }
            });
        }
        catch (DeskWriter.NotStarted later) {
            if (unknown.get()) {
                throw new DeskWriter.OutcomeUnknown("An earlier attempt's outcome is not known, so the outcome is not known", later);
            }
            throw later;
        }
    }

    /** For the tests: the retry, to read what it did. */
    Retry retry() {
        return this.retry;
    }

}
