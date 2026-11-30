package mobile.nimbus.assistant.assist;

import java.time.Duration;
import java.time.Instant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** The two ways a conversation leaves the database: its time is up, or the customer's data must go. */
@RestController
public class Forgetting {

    private static final Logger log = LoggerFactory.getLogger(Forgetting.class);

    public record Forgotten(int customerId, int conversations) {
    }

    private final Conversations conversations;

    private final PendingDecisions pending;

    private final Duration runningTimeout;

    public Forgetting(Conversations conversations, PendingDecisions pending,
            @Value("${nimbus.assist.decisions.running-timeout:5m}") Duration runningTimeout) {
        this.conversations = conversations;
        this.pending = pending;
        this.runningTimeout = runningTimeout;
    }

    /**
     * Runs again and again while the service is up, on every instance of it. Without it, expired
     * conversations stay for ever, and a decision whose request died stays "running" for ever.
     */
    @Scheduled(fixedDelayString = "${nimbus.assist.memory.sweep-every:15m}",
            initialDelayString = "${nimbus.assist.memory.sweep-every:15m}")
    public void sweep() {
        Instant now = Instant.now();
        int gone = this.conversations.forgetExpired(now);
        int tidied = this.pending.forgetOrphans();
        int stuck = this.pending.failStale(now.minus(this.runningTimeout));
        if (gone + tidied + stuck > 0) {
            log.info("MEMORY forgot {} expired conversations, tidied {} decisions, gave up on {} that were stuck", gone,
                    tidied, stuck);
        }
    }

    /** Deletes everything the assistant remembers about one customer. */
    @mobile.nimbus.assistant.guard.WorksWithoutAModel
    @DeleteMapping("/customers/{customerId}/conversations")
    public Forgotten forget(@PathVariable int customerId) {
        int gone = this.conversations.forgetCustomer(customerId);
        this.pending.forgetOrphans();
        log.info("MEMORY forgot {} conversations of customer {} on request", gone, customerId);
        return new Forgotten(customerId, gone);
    }
}
