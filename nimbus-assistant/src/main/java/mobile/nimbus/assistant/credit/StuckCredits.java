package mobile.nimbus.assistant.credit;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.core.IntervalFunction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Section 17. A credit that a person approved and that nobody has written: the answer was lost,
 * billing was down, the breaker was open, or the instance that took the decision died after it.
 * Nobody has to call /settle any more. This job looks for such credits on every instance, claims
 * a few, and does what is left, with the desk's patience. A credit that still cannot be written is
 * tried again later, after a wait that grows, and after the last try it is a person's.
 */
@Component
public class StuckCredits {

    private static final Logger log = LoggerFactory.getLogger(StuckCredits.class);

    private final Credits credits;

    private final CreditDesk desk;

    private final CircuitBreaker breaker;

    private final Duration after;

    private final Duration lease;

    private final int maxTries;

    private final int batch;

    /** The wait before the next try, by the number of tries so far. The same function as the desk's retry, in minutes. */
    private final IntervalFunction waits;

    @org.springframework.beans.factory.annotation.Autowired
    public StuckCredits(Credits credits, CreditDesk desk, PatientWriter writer, @Value("${nimbus.credits.stuck.after}") Duration after,
            @Value("${nimbus.credits.stuck.lease}") Duration lease, @Value("${nimbus.credits.stuck.max-tries}") int maxTries,
            @Value("${nimbus.credits.stuck.batch}") int batch, @Value("${nimbus.credits.stuck.first-wait}") Duration firstWait,
            @Value("${nimbus.credits.stuck.max-wait}") Duration maxWait) {
        this(credits, desk, writer.breaker(), after, lease, maxTries, batch,
                IntervalFunction.ofExponentialRandomBackoff(firstWait, 2.0, 0.5, maxWait));
    }

    StuckCredits(Credits credits, CreditDesk desk, CircuitBreaker breaker, Duration after, Duration lease, int maxTries, int batch,
            IntervalFunction waits) {
        this.credits = credits;
        this.desk = desk;
        this.breaker = breaker;
        this.after = after;
        this.lease = lease;
        this.maxTries = maxTries;
        this.batch = batch;
        this.waits = waits;
    }

    @Scheduled(fixedDelayString = "${nimbus.credits.stuck.every}", initialDelayString = "${nimbus.credits.stuck.every}")
    public void pass() {
        // One credit at a time, each claimed with a lease of its own. A lease that began for a whole batch would run out
        // while the credits before it were worked on, and another instance would claim them a second time.
        for (int n = 0; n < this.batch; n++) {
            // Half open is let through: then the first write of this pass is the breaker's one trial.
            if (this.breaker.getState() == CircuitBreaker.State.OPEN) {
                // Writes are failing of late. A claim now would be refused and given back at once: a lease and a
                // NOT_TRIED entry in the trail for nothing. giveBack is for a breaker that opens during a pass.
                log.info("STUCK the breaker is open: no credit is tried in this pass");
                return;
            }
            // In microseconds, as the database keeps it: the end of this lease is also its name.
            Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
            List<String> claimed = this.credits.claimStuck(now, this.after, this.lease, this.maxTries, 1);
            if (claimed.isEmpty()) {
                return;
            }
            String reference = claimed.getFirst();
            Instant leaseEnds = now.plus(this.lease);
            int tries = this.credits.triesOf(reference);
            try {
                var after = this.desk.settle(reference);
                log.info("STUCK credit {} is {} after try {} of the job", reference, after.status(), tries);
            }
            catch (CreditDesk.NotYetApplied stillNot) {
                if (stillNot.getCause() instanceof CallNotPermittedException) {
                    // The breaker opened during this pass, and billing was not asked: the try is given back, and the pass ends.
                    this.credits.giveBack(reference, leaseEnds);
                    log.info("STUCK the breaker is open: credit {} was not tried, and this pass ends", reference);
                    return;
                }
                Instant next = Instant.now().plusMillis(this.waits.apply(tries));
                boolean mine = this.credits.tryAgainAt(reference, leaseEnds, next, this.maxTries, Instant.now());
                log.warn("STUCK credit {} is still not written after try {} of {}; {}", reference, tries, this.maxTries,
                        !mine ? "its lease ran out, and another instance has it now"
                                : tries >= this.maxTries ? "it is left for a person" : "the next try is due at " + next);
            }
            catch (RuntimeException broken) {
                // A bug of ours, not billing. The try counts like any other, so that after the last one a person has it.
                log.error("STUCK credit {} broke the job", reference, broken);
                Instant next = Instant.now().plusMillis(this.waits.apply(tries));
                this.credits.tryAgainAt(reference, leaseEnds, next, this.maxTries, Instant.now());
            }
        }
    }

}
