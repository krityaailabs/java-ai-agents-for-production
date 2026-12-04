package mobile.nimbus.outage;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
class DeliveredTwiceTest extends WithBrokerAndDatabase {

    @Autowired
    LineEvents events;

    @Autowired
    Sms sms;

    @Autowired
    Incidents incidents;

    private int texts(String line) {
        return count("SELECT count(*) FROM outage.sms_out WHERE line = ?", line);
    }

    @Test
    void anEventFromTheBrokerBecomesOneTextMessage() {
        publish(down("t1-1", "+915550000001", "T-4117"));

        await(() -> texts("+915550000001") == 1);
    }

    @Test
    void theSameEventPublishedTwiceIsOneTextMessage() {
        publish(down("t2-1", "+915550000002", "T-4117"));
        publish(down("t2-1", "+915550000002", "T-4117"));
        // Texts are written when the incident has settled, after a quiet second: by then both copies have been read.
        // Which rule dropped the copy, the note or the order rule, this test does not tell; the twenty deliveries do.
        publish(down("t2-2", "+915550000003", "T-4117"));

        await(() -> texts("+915550000003") == 1);
        assertThat(texts("+915550000002")).isEqualTo(1);
    }

    @Test
    void withoutTheNoteTheSameEventIsStillOneLineOfItsIncident() {
        var forgetful = new LineEvents(this.jdbc, this.sms, this.incidents, false, false);
        var event = new LineEvent("t3-1", "+915550000004", "T-4117", "DOWN", 1, Instant.parse("2026-11-12T09:14:00Z"));

        forgetful.handle(event);
        forgetful.handle(event);

        await(() -> texts("+915550000004") == 1);
    }

    @Test
    void twentyDeliveriesOfOneEventAtTheSameMomentAreOneTextMessage() throws Exception {
        var event = new LineEvent("t4-1", "+915550000005", "T-4117", "DOWN", 1, Instant.parse("2026-11-12T09:14:00Z"));
        var go = new CountDownLatch(1);
        var handled = new ArrayList<Future<Boolean>>();
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int n = 0; n < 20; n++) {
                handled.add(threads.submit(() -> {
                    go.await();
                    return this.events.handle(event);
                }));
            }
            go.countDown();
        }

        // Every delivery ended without an error, and exactly one of them did the work. A SELECT before the
        // INSERT would fail here: the deliveries that lost would end with an error from the primary key.
        var outcomes = new ArrayList<Boolean>();
        for (var one : handled) {
            outcomes.add(one.get());
        }
        assertThat(outcomes).containsOnlyOnce(true).hasSize(20);
        await(() -> texts("+915550000005") == 1);
    }

    @Test
    void anIdThatComesAgainWithOtherContentIsNotActedOnAgain() {
        var first = new LineEvent("t5-1", "+915550000006", "T-4117", "DOWN", 1, Instant.parse("2026-11-12T09:14:00Z"));
        var other = new LineEvent("t5-1", "+915550000007", "T-4117", "DOWN", 1, Instant.parse("2026-11-12T09:14:00Z"));

        assertThat(this.events.handle(first)).isTrue();
        assertThat(this.events.handle(other)).isFalse();

        // From lecture 19.7 a line's text comes when its incident has settled.
        await(() -> texts("+915550000006") == 1);
        assertThat(texts("+915550000007")).isZero();
    }
}
