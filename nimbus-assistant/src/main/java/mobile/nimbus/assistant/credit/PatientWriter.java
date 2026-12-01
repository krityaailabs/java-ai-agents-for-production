package mobile.nimbus.assistant.credit;

import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig.SlidingWindowType;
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
 * answer, and is never asked again. And when writes keep failing, the desk stops asking for a
 * while: a circuit breaker inside the retry, so that every attempt counts, and an attempt that the
 * breaker does not let through is not tried again.
 */
@Primary
@Component
public class PatientWriter implements CreditWriter {

    private static final Logger log = LoggerFactory.getLogger(PatientWriter.class);

    private final CreditWriter writer;

    private final Retry retry;

    private final CircuitBreaker breaker;

    @Autowired
    public PatientWriter(DeskWriter writer, @Value("${nimbus.credits.retry.max-attempts}") int maxAttempts,
            @Value("${nimbus.credits.retry.first-wait}") Duration firstWait,
            @Value("${nimbus.credits.retry.max-wait}") Duration maxWait,
            @Value("${nimbus.credits.breaker.window}") int window, @Value("${nimbus.credits.breaker.minimum-calls}") int minimumCalls,
            @Value("${nimbus.credits.breaker.failure-rate}") float failureRate,
            @Value("${nimbus.credits.breaker.open-for}") Duration openFor) {
        this((CreditWriter) writer, maxAttempts, firstWait, maxWait, breaker(window, minimumCalls, failureRate, openFor, Clock.systemUTC()));
    }

    PatientWriter(CreditWriter writer, int maxAttempts, Duration firstWait, Duration maxWait) {
        this(writer, maxAttempts, firstWait, maxWait, CircuitBreakerConfig.custom().slidingWindowSize(100).minimumNumberOfCalls(100).build());
    }

    /**
     * The breaker. It looks at the last {@code window} attempts, and opens when at least {@code minimumCalls} of them were
     * made and at least {@code failureRate} percent of them failed. Open, it lets no attempt through for {@code openFor}.
     * Then it lets one through, and that one decides: closed again, or open again.
     */
    static CircuitBreakerConfig breaker(int window, int minimumCalls, float failureRate, Duration openFor, Clock clock) {
        return CircuitBreakerConfig.custom()
            .slidingWindowType(SlidingWindowType.COUNT_BASED)
            .slidingWindowSize(window)
            .minimumNumberOfCalls(minimumCalls)
            .failureRateThreshold(failureRate)
            .waitDurationInOpenState(openFor)
            .permittedNumberOfCallsInHalfOpenState(1)
            // Section 17, the job: open becomes half open when the time is up, not only when a call comes. The job makes no
            // call while the breaker is open, so without this the two would wait for each other for ever.
            .automaticTransitionFromOpenToHalfOpenEnabled(true)
            // Failures of billing: an outcome nobody knows, and a write that was not started in time.
            .recordExceptions(DeskWriter.OutcomeUnknown.class, DeskWriter.NotStarted.class)
            // Everything else is not billing failing: a no (billing at work), the desk turned away, a bug of ours. With a list of
            // recorded exceptions, any other one would count as a success, and could close a half open breaker. So it is ignored.
            .ignoreException(thrown -> !(thrown instanceof DeskWriter.OutcomeUnknown || thrown instanceof DeskWriter.NotStarted))
            .clock(clock)
            .build();
    }

    PatientWriter(CreditWriter writer, int maxAttempts, Duration firstWait, Duration maxWait, CircuitBreakerConfig breaker) {
        this.writer = writer;
        this.breaker = CircuitBreaker.of("credit-write", breaker);
        this.breaker.getEventPublisher()
            .onStateTransition(event -> log.warn("BREAKER {}: {}", event.getCircuitBreakerName(), event.getStateTransition()))
            .onCallNotPermitted(event -> log.warn("BREAKER {}: open, the write is not tried", event.getCircuitBreakerName()));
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
     * One step of the desk, with patience. The breaker inside, the retry outside: every attempt asks the breaker, and
     * every attempt is counted by it. An attempt whose outcome is not known makes the whole step not known, whatever a
     * later attempt says: "not started" and "not tried" are true of that later attempt only.
     */
    private void patiently(Credit credit, Runnable step) {
        AtomicInteger attempt = new AtomicInteger();
        AtomicBoolean unknown = new AtomicBoolean();
        Runnable once = CircuitBreaker.decorateRunnable(this.breaker, () -> {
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
        try {
            this.retry.executeRunnable(once);
        }
        catch (DeskWriter.NotStarted | CallNotPermittedException later) {
            if (unknown.get()) {
                throw new DeskWriter.OutcomeUnknown("An earlier attempt's outcome is not known, so the outcome is not known", later);
            }
            throw later;
        }
    }

    /** Section 17: taking a credit back is a write too, with the same patience and the same breaker. */
    @Override
    public void reverse(Credit credit) {
        patiently(credit, () -> this.writer.reverse(credit));
    }

    /** For the tests, and for whoever wants to know before asking: the breaker. */
    CircuitBreaker breaker() {
        return this.breaker;
    }

    /** For the tests: the retry, to read what it did. */
    Retry retry() {
        return this.retry;
    }

}
