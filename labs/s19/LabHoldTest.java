package mobile.nimbus.outage;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Lab 19: an incident with more lines than nimbus.outage.hold-above is not texted by itself.
 * It is held, with its text written, until a person releases it. Copy this file to
 * nimbus-outage/src/test/java/mobile/nimbus/outage/ and run:
 *
 *   ./mvnw -q -pl nimbus-outage test -Dtest=LabHoldTest
 */
@SpringBootTest(properties = "nimbus.outage.hold-above=20")
class LabHoldTest extends WithBrokerAndDatabase {

    @Autowired
    LineEvents events;

    @Autowired
    Incidents incidents;

    private void down(String tower, int first, int lines) {
        for (int n = first; n < first + lines; n++) {
            this.events.handle(new LineEvent(tower + "-" + n, "+9155590%05d".formatted(n), tower, "DOWN", 1,
                    Instant.parse("2026-11-12T09:14:00Z").plusMillis(n)));
        }
    }

    private long incident(String tower) {
        return this.jdbc.sql("SELECT id FROM outage.incident WHERE tower = ?").param(tower).query(Long.class).single();
    }

    private String state(String tower) {
        return this.jdbc.sql("SELECT state FROM outage.incident WHERE tower = ?").param(tower).query(String.class).single();
    }

    private int texts(int first, int last) {
        return count("SELECT count(*) FROM outage.sms_out WHERE line BETWEEN ? AND ?", "+9155590%05d".formatted(first),
                "+9155590%05d".formatted(last));
    }

    @Test
    void anIncidentWithMoreLinesThanTheLimitIsHeldAndNobodyIsTexted() {
        down("T-5001", 1, 30);

        await(() -> state("T-5001").equals("HELD"));
        assertThat(texts(1, 30)).isZero();
        assertThat(this.jdbc.sql("SELECT notice FROM outage.incident WHERE tower = 'T-5001'").query(String.class).single())
            .isEqualTo(LineEvents.DOWN_TEXT.formatted("T-5001"));
    }

    @Test
    void anIncidentUpToTheLimitIsTextedAsBefore() {
        down("T-5002", 101, 20);

        await(() -> state("T-5002").equals("NOTIFIED"));
        assertThat(texts(101, 120)).isEqualTo(20);
    }

    @Test
    void aHeldIncidentThatIsReleasedIsTextedOnceHoweverOftenItIsReleased() {
        down("T-5003", 201, 25);
        await(() -> state("T-5003").equals("HELD"));

        assertThat(this.incidents.release(incident("T-5003"))).isEqualTo(25);
        assertThat(this.incidents.release(incident("T-5003"))).isZero();

        assertThat(state("T-5003")).isEqualTo("NOTIFIED");
        assertThat(texts(201, 225)).isEqualTo(25);
    }

    @Test
    void aLineThatCameBackWhileTheIncidentWasHeldIsNotTextedOnRelease() {
        down("T-5004", 301, 21);
        await(() -> state("T-5004").equals("HELD"));
        this.events.handle(new LineEvent("T-5004-301-UP", "+915559000301", "T-5004", "UP", 2,
                Instant.parse("2026-11-12T09:15:00Z")));

        assertThat(this.incidents.release(incident("T-5004"))).isEqualTo(20);
        assertThat(texts(301, 301)).isZero();
    }
}
