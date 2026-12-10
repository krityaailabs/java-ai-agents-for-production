package mobile.nimbus.assistant.credit;

import java.time.Instant;

import mobile.nimbus.assistant.guard.Switches;
import mobile.nimbus.assistant.loop.AgentLoop.Run;
import mobile.nimbus.assistant.meter.Tasks;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Section 17. Finishes credit runs whose instance died while they worked. Every instance looks, and
 * each run is taken over by one. A run that has been taken over too often is ended with our sentence
 * for a run that could not finish: something in it breaks every execution, and trying again forever
 * would only cost model calls.
 */
@Component
public class UnfinishedRuns {

    private static final Logger log = LoggerFactory.getLogger(UnfinishedRuns.class);

    private final Runs runs;

    private final CreditAgent agent;

    private final int maxAttempts;

    /** Section 21: the kill switches. The job has no door in front of it, so it asks them itself. */
    private final Switches switches;

    public UnfinishedRuns(Runs runs, CreditAgent agent, @Value("${nimbus.credits.runs.max-attempts}") int maxAttempts,
            Switches switches) {
        this.switches = switches;
        this.runs = runs;
        this.agent = agent;
        this.maxAttempts = maxAttempts;
    }

    @Scheduled(fixedDelayString = "${nimbus.credits.runs.look-every}", initialDelayString = "${nimbus.credits.runs.look-every}")
    public void pass() {
        if (!this.switches.on(Switches.MODEL) || !this.switches.on(Switches.CREDITS)) {
            // Section 21: while the credit agent is switched off, a run that was left half done stays as it is written
            // down. Taking it over now would only count an attempt against it: its next model call would be refused.
            return;
        }
        // One run for each claim, each with a lease of its own, as the job of lecture 17.6 claims credits.
        for (int n = 0; n < 5; n++) {
            java.util.List<Runs.Kept> claimed = this.runs.takeOver(Instant.now(), 1);
            if (claimed.isEmpty()) {
                return;
            }
            Runs.Kept kept = claimed.getFirst();
            if (kept.attempts() > this.maxAttempts) {
                log.warn("RUN {} for customer {} was taken over {} times; it is ended without an answer", kept.id(),
                        kept.customerId(), kept.attempts() - 1);
                this.agent.giveUp(kept);
                continue;
            }
            if (kept.state().isEmpty()) {
                // Started under the app's key, and never written down: there is nothing to go on from, and this row does not
                // hold the request. The app's next request with its key finds this sentence (lecture 17.10).
                log.warn("RUN {} for customer {} died before its first step; it is ended, and the app is told to send it again",
                        kept.id(), kept.customerId());
                this.agent.giveUp(kept);
                continue;
            }
            log.info("RUN {} for customer {} taken over (execution {}), going on from where it was written down", kept.id(),
                    kept.customerId(), kept.attempts());
            try {
                // Section 23: nobody's request is waiting here, so the job opens the task itself. Its model calls are the credits' cost.
                Run run = Tasks.asTask("credits", () -> this.agent.goOn(kept, event -> log.debug("EVENT {}", event)));
                log.info("RUN {} for customer {} finished after the takeover: {}", kept.id(), kept.customerId(), run.stop());
            }
            catch (RuntimeException broken) {
                // Its lease runs out, and it is taken over again, up to the limit.
                log.error("RUN {} broke again after the takeover", kept.id(), broken);
            }
        }
    }

}
