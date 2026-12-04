package mobile.nimbus.outage;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * What two things at the same moment do to an incident. Nothing settles by itself here: each test
 * moves its incidents, so that it can choose the moment.
 */
@SpringBootTest(properties = "nimbus.outage.settle-every=1h")
class RaceTest extends WithBrokerAndDatabase {

    @Autowired
    LineEvents events;

    @Autowired
    Incidents incidents;

    @Autowired
    PlatformTransactionManager transactions;

    @Autowired
    Assessor assessor;

    private static LineEvent event(String tower, int n, String status, int seq) {
        return new LineEvent(tower + "-" + n + "-" + status + "-" + seq, "+91555%07d".formatted(n), tower, status, seq,
                Instant.parse("2026-11-12T09:14:00Z"));
    }

    private int texts(int n) {
        return count("SELECT count(*) FROM outage.sms_out WHERE line = ?", "+91555%07d".formatted(n));
    }

    /** Puts a tower's incident where the step that tells its customers takes it: in assessment. */
    private long ready(String tower) {
        long id = settled(tower);
        this.jdbc.sql("UPDATE outage.incident SET state = 'ASSESSING' WHERE id = ?").param(id).update();
        return id;
    }

    /** Settles a tower's open incident at once. */
    private long settled(String tower) {
        long id = this.jdbc.sql("SELECT id FROM outage.incident WHERE tower = ? AND state = 'OPEN'")
            .param(tower)
            .query(Long.class)
            .single();
        this.jdbc.sql("UPDATE outage.incident SET state = 'SETTLED' WHERE id = ?").param(id).update();
        return id;
    }

    @Test
    void aLineThatComesBackWhileItsCustomersAreBeingToldIsNotLeftWithAFaultText() throws Exception {
        this.events.handle(event("T-9101", 810_001, "DOWN", 1));
        long id = ready("T-9101");
        var upWritten = new CountDownLatch(1);
        var commit = new CountDownLatch(1);
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            // The event that brings the line back: written, and not committed yet.
            var up = threads.submit(() -> new TransactionTemplate(this.transactions).execute(transaction -> {
                this.events.handle(event("T-9101", 810_001, "UP", 2));
                upWritten.countDown();
                await(() -> commit.getCount() == 0);
                return true;
            }));
            assertThat(upWritten.await(10, TimeUnit.SECONDS)).isTrue();
            var told = threads.submit(() -> this.incidents.notify(id, "fault", null));
            Thread.sleep(500);
            commit.countDown();
            up.get();
            told.get();
        }

        // The line is up, so its customer gets nothing: no fault text that would never be followed by "fixed".
        assertThat(texts(810_001)).isZero();
    }

    @Test
    void twoWorkersThatTellTheSameIncidentsAtOnceTellEachCustomerOnce() throws Exception {
        for (int n = 1; n <= 50; n++) {
            this.events.handle(event("T-9102", 820_000 + n, "DOWN", 1));
        }
        settled("T-9102");
        var one = new Settling(this.incidents, this.assessor, Duration.ofMinutes(2), 2, 3);
        var two = new Settling(this.incidents, this.assessor, Duration.ofMinutes(2), 2, 3);
        var go = new CountDownLatch(1);
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            threads.submit(() -> {
                go.await();
                one.tick();
                return null;
            });
            threads.submit(() -> {
                go.await();
                two.tick();
                return null;
            });
            go.countDown();
        }

        // The assessments run on threads of their own; without an assistant each ends with the plain text.
        await(() -> count("SELECT count(*) FROM outage.incident WHERE tower = 'T-9102' AND state = 'NOTIFIED'") == 1);
        Thread.sleep(500);
        assertThat(count("SELECT count(*) FROM outage.sms_out WHERE line LIKE '+915550820%'")).isEqualTo(50);
        assertThat(count("SELECT count(DISTINCT line) FROM outage.sms_out WHERE line LIKE '+915550820%'")).isEqualTo(50);
    }

    @Test
    void aLineInTwoIncidentsIsToldOnce() {
        this.events.handle(event("T-9103", 830_001, "DOWN", 1));
        long first = ready("T-9103");
        // Its up event was lost; it is down again, and the tower's first incident is no longer open.
        this.events.handle(event("T-9103", 830_001, "DOWN", 3));
        long second = ready("T-9103");

        this.incidents.notify(second, "fault", null);
        this.incidents.notify(first, "fault", null);

        assertThat(texts(830_001)).isEqualTo(1);
    }

    @Test
    void anIncidentWhoseWorkerDiedIsTakenAgainAndAfterTheLastAttemptToldWithoutTheAgent() {
        this.events.handle(event("T-9104", 840_001, "DOWN", 1));
        long id = settled("T-9104");
        var settling = new Settling(this.incidents, this.assessor, Duration.ofMillis(1), 2, 2);
        // Two workers took it and died: each claim is an attempt, and each is given back when it is stale.
        for (int attempt = 1; attempt <= 2; attempt++) {
            assertThat(this.incidents.claim(id)).isEqualTo(attempt);
            await(() -> this.incidents.unclaimStale(Duration.ofMillis(1)) == 1);
        }

        settling.tick();

        await(() -> texts(840_001) == 1);
        assertThat(count("SELECT attempts FROM outage.incident WHERE id = ?", id)).isEqualTo(3);
        assertThat(this.jdbc.sql("SELECT body FROM outage.sms_out WHERE line = '+915550840001'").query(String.class).single())
            .isEqualTo(LineEvents.DOWN_TEXT.formatted("T-9104"));
    }
}
