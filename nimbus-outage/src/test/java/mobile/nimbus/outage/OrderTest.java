package mobile.nimbus.outage;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/** What arrives in the wrong order, one event after the other, without a broker in between. */
@SpringBootTest
class OrderTest extends WithBrokerAndDatabase {

    @Autowired
    Sms sms;

    @Autowired
    Incidents incidents;

    private static LineEvent event(String id, String line, String status, int seq) {
        return new LineEvent(id, line, "T-4117", status, seq, Instant.parse("2026-11-12T09:14:00Z"));
    }

    private List<String> texts(String line) {
        return this.jdbc.sql("SELECT body FROM outage.sms_out WHERE line = ? ORDER BY id").param(line).query(String.class).list();
    }

    private String status(String line) {
        return this.jdbc.sql("SELECT status FROM outage.line_state WHERE line = ?").param(line).query(String.class).single();
    }

    @Test
    void anUpThatArrivesBeforeItsDownLeavesTheLineDownWhenArrivalDecides() {
        var lastWins = new LineEvents(this.jdbc, this.sms, this.incidents, true, false);

        lastWins.handle(event("o1-UP", "+915550000301", "UP", 2));
        lastWins.handle(event("o1-DOWN", "+915550000301", "DOWN", 1));

        assertThat(status("+915550000301")).isEqualTo("DOWN");
        // The line is up. Its customer is told that it is not.
        await(() -> texts("+915550000301").size() == 1);
        assertThat(texts("+915550000301")).singleElement().asString().contains("will text you when it is fixed");
    }

    @Test
    void anUpThatArrivesBeforeItsDownWinsWhenTheNumberDecides() {
        var byNumber = new LineEvents(this.jdbc, this.sms, this.incidents, true, true);

        byNumber.handle(event("o2-UP", "+915550000302", "UP", 2));
        byNumber.handle(event("o2-DOWN", "+915550000302", "DOWN", 1));

        assertThat(status("+915550000302")).isEqualTo("UP");
        // It was never told about a fault, so it is not told that the fault is fixed.
        assertThat(texts("+915550000302")).isEmpty();
    }

    @Test
    void theNumberAlsoStopsTheSameEventTwiceEvenWithoutTheNote() {
        var byNumberOnly = new LineEvents(this.jdbc, this.sms, this.incidents, false, true);

        byNumberOnly.handle(event("o3-DOWN", "+915550000303", "DOWN", 1));
        byNumberOnly.handle(event("o3-DOWN", "+915550000303", "DOWN", 1));

        assertThat(count("SELECT count(*) FROM outage.incident_line WHERE line = '+915550000303'")).isEqualTo(1);
    }
}
