package mobile.nimbus.outage;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;

import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;

import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Once a second: settle what has gone quiet, have what has settled assessed, and tell its
 * customers. Every step is a conditional update, so two workers that do this at the same time
 * assess each incident once and tell nobody twice. An assessment runs on a thread of its own:
 * it waits for a model, and the next incident should not wait for it. At most so many run at a
 * time, whatever the number of incidents: the provider's limits are per minute, and they are
 * shared with every other use of the same key. An incident is taken only when there is room
 * for it, so none waits in this worker while it counts as being assessed.
 */
@Component
@EnableScheduling
@RestController
class Settling {

    private static final Logger log = LoggerFactory.getLogger(Settling.class);

    private final Incidents incidents;

    private final Assessor assessor;

    private final Duration stale;

    /** After this many attempts an incident is told without the agent. */
    private final int maxAttempts;

    private final ExecutorService assessments = Executors.newVirtualThreadPerTaskExecutor();

    private final Semaphore room;

    Settling(Incidents incidents, Assessor assessor, @Value("${nimbus.outage.assessing-stale:2m}") Duration stale,
            @Value("${nimbus.outage.assessments-at-once:2}") int atOnce,
            @Value("${nimbus.outage.max-attempts:3}") int maxAttempts) {
        this.incidents = incidents;
        this.assessor = assessor;
        this.stale = stale;
        this.maxAttempts = maxAttempts;
        this.room = new Semaphore(atOnce);
    }

    @Scheduled(fixedDelayString = "${nimbus.outage.settle-every:1s}")
    void tick() {
        this.incidents.unclaimStale(this.stale);
        this.incidents.ids("OPEN").forEach(this.incidents::settle);
        for (long id : this.incidents.ids("SETTLED")) {
            if (!this.room.tryAcquire()) {
                // The others wait, settled, in the database, for a later tick.
                return;
            }
            boolean submitted = false;
            try {
                int attempt = this.incidents.claim(id);
                if (attempt > 0) {
                    this.assessments.submit(() -> {
                        try {
                            assessAndTell(id, attempt);
                        }
                        catch (RuntimeException failed) {
                            // Nobody asks this thread how it ended. The incident stays in assessment and is taken again later.
                            log.error("OUTAGE incident {} could not be assessed and told; it is tried again later", id, failed);
                        }
                        finally {
                            this.room.release();
                        }
                    });
                    submitted = true;
                }
            }
            finally {
                // The room is given back here unless a task now holds it: also when the claim itself failed.
                if (!submitted) {
                    this.room.release();
                }
            }
        }
    }

    private void assessAndTell(long id, int attempt) {
        var incident = this.incidents.incident(id);
        if (attempt > this.maxAttempts) {
            // Taken this often and never told: the agent is not asked again. The customers get the plain text now.
            log.warn("OUTAGE incident {} taken {} times; told without an assessment", id, attempt);
            this.incidents.notify(id, Notices.of(incident.tower(), null), null);
            return;
        }
        var assessment = this.assessor.assess(new Assessor.Incident(incident.tower(), incident.lines(), incident.from(),
                incident.to()));
        this.incidents.notify(id, Notices.of(incident.tower(), assessment), assessment == null ? null : assessment.kind());
    }

    @PreDestroy
    void stop() {
        this.assessments.shutdownNow();
    }

    @GetMapping("/internal/incidents")
    List<Incidents.Incident> incidents() {
        return this.incidents.all();
    }
}
