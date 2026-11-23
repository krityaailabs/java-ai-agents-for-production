package mobile.nimbus.assistant.assist;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Proposals of the model that wait for the adviser's yes or no, and what became of each one.
 *
 * Each is a row in the database. The conversation it belongs to is in the database too, so a
 * restart loses nothing, and every instance of the service sees the same rows.
 */
@Component
public class PendingDecisions {

    public static final String WAITING = "WAITING";

    public static final String RUNNING = "RUNNING";

    public static final String DONE = "DONE";

    public static final String FAILED = "FAILED";

    /**
     * @param status WAITING, RUNNING, DONE or FAILED
     * @param outcome the answer that was given, as JSON; null until the status is DONE
     */
    public record Waiting(String id, String conversation, String status, int promptTokens, int completionTokens,
            String outcome) {
    }

    private final JdbcClient jdbc;

    public PendingDecisions(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Notes that a conversation has stopped for a decision, and returns the id to send the decision to. */
    public String park(String conversation, int promptTokens, int completionTokens) {
        String id = UUID.randomUUID().toString();
        this.jdbc.sql("""
                INSERT INTO asst_decision (id, conversation, status, prompt_tokens, completion_tokens, created_at)
                VALUES (?, ?, 'WAITING', ?, ?, ?)""")
            .params(id, conversation, promptTokens, completionTokens, Timestamp.from(Instant.now()))
            .update();
        return id;
    }

    public Optional<Waiting> find(String id) {
        return this.jdbc.sql("""
                SELECT id, conversation, status, prompt_tokens, completion_tokens, outcome
                FROM asst_decision WHERE id = ?""").param(id).query(Waiting.class).optional();
    }

    /** The id of the proposal of this conversation that has not been settled yet, if there is one. */
    public Optional<String> openIn(String conversation) {
        return this.jdbc.sql("""
                SELECT id FROM asst_decision
                WHERE conversation = ? AND status IN ('WAITING', 'RUNNING')
                ORDER BY created_at""").param(conversation).query(String.class).list().stream().findFirst();
    }

    /**
     * Tries to become the one request that carries this decision out. The database changes the
     * row for exactly one caller, however many arrive together and on however many instances.
     *
     * @param allow what the adviser decided; it is written down with the claim
     * @return true for that one caller; false for everybody else, and for an id that does not exist
     */
    public boolean claim(String id, boolean allow) {
        return this.jdbc.sql("""
                UPDATE asst_decision SET status = 'RUNNING', allowed = ?, claimed_at = ?
                WHERE id = ? AND status = 'WAITING'""")
            .params(allow, Timestamp.from(Instant.now()), id)
            .update() == 1;
    }

    /** Stores the answer that was given, so that every later request for the id gets the same one. */
    public void done(String id, String outcome) {
        this.jdbc.sql("UPDATE asst_decision SET status = 'DONE', outcome = ? WHERE id = ? AND status = 'RUNNING'").params(outcome, id).update();
    }

    /**
     * Tidies up after conversations have been deleted. A proposal that was still waiting goes
     * with its conversation. A settled one stays as a record that a decision was made, and how
     * it ended, but the answer text, which is about the customer, is removed from it.
     *
     * @return how many rows were deleted or emptied
     */
    public int forgetOrphans() {
        int deleted = this.jdbc.sql("""
                DELETE FROM asst_decision
                WHERE status = 'WAITING' AND conversation NOT IN (SELECT id FROM AI_SESSION)""").update();
        int emptied = this.jdbc.sql("""
                UPDATE asst_decision SET outcome = NULL
                WHERE outcome IS NOT NULL AND conversation NOT IN (SELECT id FROM AI_SESSION)""").update();
        return deleted + emptied;
    }

    /**
     * A row that has been RUNNING since before the given moment belongs to a request that died.
     * Nobody will finish it, and nobody knows whether its tool ran. It becomes FAILED.
     */
    public int failStale(Instant claimedBefore) {
        return this.jdbc.sql("UPDATE asst_decision SET status = 'FAILED' WHERE status = 'RUNNING' AND claimed_at < ?")
            .param(Timestamp.from(claimedBefore))
            .update();
    }

    /** The work broke off. Whether the tool ran is not known, so this is never retried by itself. */
    public void failed(String id) {
        this.jdbc.sql("UPDATE asst_decision SET status = 'FAILED' WHERE id = ? AND status = 'RUNNING'")
            .param(id)
            .update();
    }
}
