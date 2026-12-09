package mobile.nimbus.assistant.guard;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import mobile.nimbus.assistant.loop.AgentLoop;
import mobile.nimbus.assistant.loop.Rules.Leaving;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Questions that an answer said were passed on to an adviser. "I have passed this on" is a claim of
 * an action, and until this class no code took it. Now the row is written before the answer leaves,
 * in the same step: with the row, the sentence is true; without it, the customer does not read it.
 */
@Component
public class HandOvers {

    private static final Logger log = LoggerFactory.getLogger(HandOvers.class);

    static final String OPEN = "OPEN";

    static final String CLOSED = "CLOSED";

    /**
     * One question that waits for an adviser.
     *
     * @param question what the customer wrote, as the screen let it through: no hidden characters, no personal numbers
     * @param answer what the customer was told
     * @param why how the run ended: ANSWERED when the model itself said it would pass the question on
     * @param closedBy the adviser who dealt with it, from the adviser's token; null while it is open
     */
    public record HandOver(long id, String runId, int customerId, String question, String answer, String why, String status,
            Instant since, String closedBy, String closedNote, Instant closedAt) {
    }

    private final JdbcClient jdbc;

    public HandOvers(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Keeps the promise of an answer that says it was passed on, or takes the promise out.
     *
     * @return the answer as it was when it promises nothing or the row is written; our sentence that promises nothing
     *         when the row could not be written
     */
    public String kept(Leaving run) {
        if (!Answers.saysPassedOn(run.answer())) {
            return run.answer();
        }
        // A question to the self-service assistant is a run without a name: it gets one here, to be found by.
        String id = run.runId() != null ? run.runId() : "q-" + java.util.UUID.randomUUID();
        try {
            this.jdbc.sql("""
                    INSERT INTO asst_handover (run_id, customer_id, question, answer, why, status, created_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?)""")
                .params(id, run.customerId(), run.question(), run.answer(), run.stop().name(), OPEN, Timestamp.from(Instant.now()))
                .update();
            log.info("HANDOVER run {} of customer {} is with the advisers ({})", id, run.customerId(), run.stop());
            return run.answer();
        }
        catch (DuplicateKeyException already) {
            // The same run, ended a second time after a takeover: its row is there, and one row is the promise kept.
            return run.answer();
        }
        catch (RuntimeException failed) {
            log.error("HANDOVER run {} of customer {} could not be written; the customer is not told it was passed on",
                    id, run.customerId(), failed);
            return AgentLoop.NOT_PASSED_ON;
        }
    }

    private static final String SELECT = "SELECT id, run_id, customer_id, question, answer, why, status, created_at, closed_by, "
            + "closed_note, closed_at FROM asst_handover ";

    /** What waits for an adviser, oldest first. */
    public List<HandOver> open() {
        return this.jdbc.sql(SELECT + "WHERE status = ? ORDER BY created_at, id").param(OPEN).query(HandOvers::row).list();
    }

    public Optional<HandOver> find(long id) {
        return this.jdbc.sql(SELECT + "WHERE id = ?").param(id).query(HandOvers::row).optional();
    }

    /**
     * An adviser has dealt with it. One request closes it; a second one changes nothing.
     *
     * @return false when it was closed already, or is not there
     */
    public boolean close(long id, String by, String note, Instant at) {
        boolean closed = this.jdbc.sql("UPDATE asst_handover SET status = ?, closed_by = ?, closed_note = ?, closed_at = ? WHERE id = ? AND status = ?")
            .params(CLOSED, by, note, Timestamp.from(at), id, OPEN)
            .update() == 1;
        if (closed) {
            log.info("HANDOVER {} closed by {}", id, by);
        }
        return closed;
    }

    private static HandOver row(java.sql.ResultSet row, int n) throws java.sql.SQLException {
        return new HandOver(row.getLong("id"), row.getString("run_id"), row.getInt("customer_id"), row.getString("question"),
                row.getString("answer"), row.getString("why"), row.getString("status"), row.getTimestamp("created_at").toInstant(),
                row.getString("closed_by"), row.getString("closed_note"),
                row.getTimestamp("closed_at") == null ? null : row.getTimestamp("closed_at").toInstant());
    }

}
