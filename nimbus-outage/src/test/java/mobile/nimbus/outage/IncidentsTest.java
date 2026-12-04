package mobile.nimbus.outage;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
class IncidentsTest extends WithBrokerAndDatabase {

    @Autowired
    LineEvents events;

    private static LineEvent event(String tower, int n, String status, int seq) {
        return new LineEvent(tower + "-" + n + "-" + status, "+91555%07d".formatted(n), tower, status, seq,
                Instant.parse("2026-11-12T09:14:00Z"));
    }

    private int incidents(String tower) {
        return count("SELECT count(*) FROM outage.incident WHERE tower = ?", tower);
    }

    private int texts(String tower) {
        return count("SELECT count(*) FROM outage.sms_out WHERE body LIKE ?", "%(" + tower + ")%");
    }

    @Test
    void twoHundredLinesOfOneTowerFromTwentyThreadsAreOneIncident() throws Exception {
        var go = new CountDownLatch(1);
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int n = 1; n <= 200; n++) {
                int line = 400_000 + n;
                threads.submit(() -> {
                    go.await();
                    return this.events.handle(event("T-9001", line, "DOWN", 1));
                });
            }
            go.countDown();
        }

        assertThat(incidents("T-9001")).isEqualTo(1);
        await(() -> texts("T-9001") == 200);
        assertThat(count("SELECT count(*) FROM outage.incident WHERE tower = 'T-9001' AND state = 'NOTIFIED'")).isEqualTo(1);
    }

    @Test
    void aLineThatIsBackBeforeTheIncidentSettlesIsToldNothing() {
        this.events.handle(event("T-9002", 500_001, "DOWN", 1));
        this.events.handle(event("T-9002", 500_002, "DOWN", 1));
        this.events.handle(event("T-9002", 500_002, "UP", 2));

        await(() -> texts("T-9002") == 1);
        assertThat(count("SELECT count(*) FROM outage.sms_out WHERE line = '+915550500002'")).isZero();
    }

    @Test
    void aLineThatIsBackAfterItsCustomerWasToldIsToldOnceThatItIsFixed() {
        this.events.handle(event("T-9003", 600_001, "DOWN", 1));
        await(() -> texts("T-9003") == 1);

        this.events.handle(event("T-9003", 600_001, "UP", 2));
        this.events.handle(event("T-9003", 600_001, "UP", 2));

        assertThat(this.jdbc.sql("SELECT body FROM outage.sms_out WHERE line = '+915550600001' ORDER BY id")
            .query(String.class)
            .list()).hasSize(2).last().asString().contains("is fixed");
    }

    @Test
    void aTowerThatGoesDownAgainAfterItsCustomersWereToldIsANewIncident() {
        this.events.handle(event("T-9004", 700_001, "DOWN", 1));
        await(() -> texts("T-9004") == 1);

        this.events.handle(event("T-9004", 700_002, "DOWN", 1));

        await(() -> texts("T-9004") == 2);
        assertThat(incidents("T-9004")).isEqualTo(2);
    }
}
