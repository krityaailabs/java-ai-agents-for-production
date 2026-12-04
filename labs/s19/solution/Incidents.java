package mobile.nimbus.outage;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * An incident is one tower's outage: every line that lost the tower while the incident was
 * open. The events of an outage arrive over seconds or minutes. The customers are told once,
 * when the incident has settled: when no event has come for a while, or when it has been open
 * for long enough. A line that came back before that is told nothing.
 */
@Component
class Incidents {

    private static final Logger log = LoggerFactory.getLogger(Incidents.class);

    /**
     * @param from when the first line of the incident went down, as the network saw it; to, the last
     */
    record Incident(long id, String tower, String state, int lines, Instant from, Instant to, String kind) {
    }

    private final JdbcClient jdbc;

    private final Duration quiet;

    private final Duration maxWait;

    /** An incident with more lines than this that are still down is held for a person. 0 holds none. */
    private final int holdAbove;

    Incidents(JdbcClient jdbc, @Value("${nimbus.outage.quiet:5s}") Duration quiet,
            @Value("${nimbus.outage.max-wait:60s}") Duration maxWait, @Value("${nimbus.outage.hold-above:0}") int holdAbove) {
        this.jdbc = jdbc;
        this.quiet = quiet;
        this.maxWait = maxWait;
        this.holdAbove = holdAbove;
    }

    /**
     * Puts a line into its tower's open incident, and opens one if there is none. Runs inside
     * the transaction of the event. The incident's row is locked for sharing: once the incident
     * exists, events of the same tower do not wait for each other, and it cannot settle while one
     * of them is open. Only the events that arrive while it is being opened wait for that.
     */
    void addLine(String tower, String line, Instant at) {
        Long id = open(tower);
        if (id == null) {
            // Two events may open the same tower's incident at the same moment. The unique index lets one of them.
            this.jdbc.sql("INSERT INTO outage.incident (tower) VALUES (?) ON CONFLICT (tower) WHERE state = 'OPEN' DO NOTHING")
                .param(tower)
                .update();
            id = open(tower);
        }
        this.jdbc.sql("""
                INSERT INTO outage.incident_line (incident_id, line, event_at) VALUES (?, ?, ?)
                ON CONFLICT (incident_id, line) DO UPDATE SET added_at = now()""")
            .param(id)
            .param(line)
            .param(java.sql.Timestamp.from(at))
            .update();
    }

    private Long open(String tower) {
        return this.jdbc.sql("SELECT id FROM outage.incident WHERE tower = ? AND state = 'OPEN' FOR SHARE")
            .param(tower)
            .query(Long.class)
            .optional()
            .orElse(null);
    }

    /**
     * A line is back. If its customer was told about the fault, it is told that the fault is
     * fixed, once. Runs inside the transaction of the event.
     *
     * @return true when the customer is to be told
     */
    boolean lineBack(String line) {
        return this.jdbc.sql("UPDATE outage.incident_line SET told_down = false WHERE line = ? AND told_down")
            .param(line)
            .update() > 0;
    }

    List<Long> ids(String state) {
        return this.jdbc.sql("SELECT id FROM outage.incident WHERE state = ? ORDER BY id").param(state).query(Long.class).list();
    }

    /**
     * Settles an open incident whose last line came long enough ago, or that has been open for
     * long enough. The row is locked first, so every event that is adding a line has finished.
     *
     * @return true when it settled
     */
    @Transactional
    boolean settle(long id) {
        boolean open = this.jdbc.sql("SELECT state FROM outage.incident WHERE id = ? FOR UPDATE")
            .param(id)
            .query(String.class)
            .single()
            .equals("OPEN");
        if (!open) {
            return false;
        }
        // A statement of its own, so that it sees the lines that the events before the lock had added.
        int settled = this.jdbc.sql("""
                UPDATE outage.incident i SET state = 'SETTLED', settled_at = now() WHERE i.id = ?
                AND (i.opened_at < now() - make_interval(secs => ?)
                     OR NOT EXISTS (SELECT 1 FROM outage.incident_line l
                                    WHERE l.incident_id = i.id AND l.added_at > now() - make_interval(secs => ?)))""")
            .param(id)
            .param(this.maxWait.toMillis() / 1000.0)
            .param(this.quiet.toMillis() / 1000.0)
            .update();
        return settled == 1;
    }

    /**
     * Takes a settled incident for assessment. Only one worker gets it: the update is conditional.
     * This is the lease of lecture 17.9, on the database's clock, with a count of the attempts.
     *
     * @return the how-manieth attempt this is, for the worker that got it; 0 for every other
     */
    int claim(long id) {
        return this.jdbc.sql("""
                UPDATE outage.incident SET state = 'ASSESSING', claimed_at = now(), attempts = attempts + 1
                WHERE id = ? AND state = 'SETTLED' RETURNING attempts""")
            .param(id)
            .query(Integer.class)
            .optional()
            .orElse(0);
    }

    /**
     * An incident that has been in assessment for longer than this belongs to a worker that died.
     * It is settled again, and assessed again: that may be a second model run for it. No fencing
     * is needed: the only effect of an assessment is the one conditional update in notify, and
     * whichever worker gets there first tells the customers; the other finds them told.
     */
    int unclaimStale(Duration stale) {
        return this.jdbc.sql("""
                UPDATE outage.incident SET state = 'SETTLED'
                WHERE state = 'ASSESSING' AND claimed_at < now() - make_interval(secs => ?)""")
            .param(stale.toMillis() / 1000.0)
            .update();
    }

    /**
     * Tells every line of an assessed incident that is still down, with one text, in one
     * statement, and marks the incident as told. Done once: the incident must still be in assessment.
     *
     * @param kind what the agent said it was, or null when it said nothing
     * @return how many customers were told
     */
    @Transactional
    int notify(long id, String notice, String kind) {
        if (this.holdAbove > 0 && stillDown(id) > this.holdAbove) {
            // Too many people to text on the word of a program. The text is kept; a person releases it.
            this.jdbc.sql("UPDATE outage.incident SET state = 'HELD', notice = ?, kind = ? WHERE id = ? AND state = 'ASSESSING'")
                .param(notice)
                .param(kind)
                .param(id)
                .update();
            log.info("OUTAGE incident {} is held: more than {} customers", id, this.holdAbove);
            return 0;
        }
        int mine = this.jdbc.sql(
                "UPDATE outage.incident SET state = 'NOTIFIED', notice = ?, kind = ? WHERE id = ? AND state = 'ASSESSING'")
            .param(notice)
            .param(kind)
            .param(id)
            .update();
        if (mine == 0) {
            return 0;
        }
        return tell(id, notice);
    }

    /**
     * Texts a held incident with the text it was held with. Done once: the incident must still be held.
     *
     * @return how many customers were told
     */
    @Transactional
    int release(long id) {
        String notice = this.jdbc.sql("UPDATE outage.incident SET state = 'NOTIFIED' WHERE id = ? AND state = 'HELD' RETURNING notice")
            .param(id)
            .query(String.class)
            .optional()
            .orElse(null);
        return notice == null ? 0 : tell(id, notice);
    }

    private int stillDown(long id) {
        return this.jdbc.sql("""
                SELECT count(*) FROM outage.incident_line l JOIN outage.line_state s ON s.line = l.line
                WHERE l.incident_id = ? AND s.status = 'DOWN'""").param(id).query(Integer.class).single();
    }

    private int tell(long id, String notice) {
        // First the status of each line, locked, in the order of the numbers. An event of one of these lines that is
        // being written holds its row: we wait until it has committed. One that comes later waits for us, and then
        // finds its line told, so a line that comes back is told that it is fixed.
        this.jdbc.sql("""
                SELECT s.line FROM outage.line_state s JOIN outage.incident_line l ON l.line = s.line
                WHERE l.incident_id = ? ORDER BY s.line FOR UPDATE OF s""").param(id).query(String.class).list();
        // A statement of its own, so that it reads what those events committed. A line that is up is not told; nor is
        // a line whose customer another incident has told and not yet told that it is fixed.
        int told = this.jdbc.sql("""
                WITH told AS (
                    UPDATE outage.incident_line l SET told_down = true FROM outage.line_state s
                    WHERE l.incident_id = ? AND s.line = l.line AND s.status = 'DOWN'
                    AND NOT EXISTS (SELECT 1 FROM outage.incident_line o
                                    WHERE o.line = l.line AND o.told_down AND o.incident_id <> l.incident_id)
                    RETURNING l.line)
                INSERT INTO outage.sms_out (line, body) SELECT line, ? FROM told""")
            .param(id)
            .param(notice)
            .update();
        log.info("OUTAGE incident {} told {} customers", id, told);
        return told;
    }

    Incident incident(long id) {
        return this.jdbc.sql("""
                SELECT i.id, i.tower, i.state, count(l.line) AS lines, min(l.event_at) AS "from", max(l.event_at) AS "to", i.kind
                FROM outage.incident i LEFT JOIN outage.incident_line l ON l.incident_id = i.id WHERE i.id = ? GROUP BY i.id""").param(id).query(Incident.class).single();
    }

    List<Incident> all() {
        return this.jdbc.sql("""
                SELECT i.id, i.tower, i.state, count(l.line) AS lines, min(l.event_at) AS "from", max(l.event_at) AS "to", i.kind
                FROM outage.incident i LEFT JOIN outage.incident_line l ON l.incident_id = i.id GROUP BY i.id ORDER BY i.id""").query(Incident.class).list();
    }
}
