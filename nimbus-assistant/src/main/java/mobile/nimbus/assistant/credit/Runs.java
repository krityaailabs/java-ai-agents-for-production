package mobile.nimbus.assistant.credit;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import mobile.nimbus.assistant.loop.AgentLoop.Run;
import mobile.nimbus.assistant.loop.AgentLoop.StopReason;
import mobile.nimbus.assistant.loop.Checkpoints;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Section 17. The credit agent's runs while they work, in the table asst_run. Each execution of a run
 * has an owner, a name of its own. Only the owner writes the run, and only while the row still names
 * it: an execution that was slow, and was taken over because its lease ran out, finds that out at
 * its next write and stops, without an answer. Until then it may still do one step; if that step is
 * the proposal, both executions park it under the run's name, and that is one row.
 */
@Component
public class Runs {

    /** The row of a run now belongs to another execution. The run stops here; the other one finishes it. */
    public static class TakenOver extends Checkpoints.Lost {

        TakenOver(String runId) {
            super("The run " + runId + " was taken over by another execution");
        }

    }

    /**
     * One run.
     *
     * @param status RUNNING, WAITING or ENDED
     * @param state the run as text while it is RUNNING
     */
    public record Kept(String id, int customerId, String status, String state, String owner, int attempts, String stop, String answer) {
    }

    private final JdbcClient jdbc;

    private final TransactionTemplate together;

    /** How long an execution holds a run without writing it, before another may take it over. */
    private final Duration lease;

    public Runs(JdbcClient jdbc, PlatformTransactionManager transactions, @Value("${nimbus.credits.runs.lease}") Duration lease) {
        this.jdbc = jdbc;
        this.together = new TransactionTemplate(transactions);
        this.lease = lease;
    }

    /** A name for one execution of a run. */
    static String newOwner() {
        return UUID.randomUUID().toString();
    }

    /** The checkpoints of one execution: every write is the owner's, and renews its lease. */
    Checkpoints of(String owner) {
        return (runId, customerId, run) -> save(runId, customerId, run, owner);
    }

    void save(String runId, int customerId, String run, String owner) {
        Timestamp now = Timestamp.from(Instant.now());
        Timestamp until = Timestamp.from(Instant.now().plus(this.lease));
        int changed = this.jdbc.sql("UPDATE asst_run SET state = ?, lease_until = ?, updated_at = ? WHERE id = ? AND owner = ? AND status = 'RUNNING'")
            .params(run, until, now, runId, owner)
            .update();
        if (changed == 1) {
            return;
        }
        if (find(runId).isPresent()) {
            throw new TakenOver(runId);
        }
        // The first write of a run: its row. Two executions never start one run, so this insert has no rival.
        this.jdbc.sql("""
                INSERT INTO asst_run (id, customer_id, status, state, owner, lease_until, attempts, created_at, updated_at)
                VALUES (?, ?, 'RUNNING', ?, ?, ?, 1, ?, ?)""")
            .params(runId, customerId, run, owner, until, now, now)
            .update();
    }

    /**
     * What came of an execution. A run that waits for a person is WAITING: from here, its row in asst_credit is the run.
     * Any other run is ENDED, with its answer. The text of the run goes: it holds the customer's conversation.
     *
     * @return false when the run belongs to another execution now; then nothing was written
     */
    public boolean ended(String runId, String owner, Run run) {
        return this.jdbc.sql("""
                UPDATE asst_run SET status = ?, state = '', stop = ?, answer = ?, updated_at = ?
                WHERE id = ? AND owner = ? AND status = 'RUNNING'""")
            .params(run.stop() == StopReason.WAITING ? "WAITING" : "ENDED", run.stop().name(), run.answer(),
                    Timestamp.from(Instant.now()), runId, owner)
            .update() == 1;
    }

    /**
     * Takes over runs whose owner has not written them for longer than its lease: the instance died, or hangs. Each run
     * is claimed by one instance: rows locked by another are passed over. The claim is a new owner and a new lease.
     *
     * @return the runs claimed, each with its new owner
     */
    public List<Kept> takeOver(Instant now, int batch) {
        return this.together.execute(transaction -> {
            List<String> late = this.jdbc.sql("""
                    SELECT id FROM asst_run WHERE status = 'RUNNING' AND lease_until < ?
                    ORDER BY lease_until, id LIMIT ? FOR UPDATE SKIP LOCKED""")
                .params(Timestamp.from(now), batch)
                .query(String.class)
                .list();
            for (String id : late) {
                this.jdbc.sql("UPDATE asst_run SET owner = ?, lease_until = ?, attempts = attempts + 1, updated_at = ? WHERE id = ?")
                    .params(newOwner(), Timestamp.from(now.plus(this.lease)), Timestamp.from(now), id)
                    .update();
            }
            return late.stream().map(id -> find(id).orElseThrow()).toList();
        });
    }

    /**
     * Section 17. Starts a run under the app's name for its request: the row is written before the run begins, so that
     * a second request with the same name finds it. The index on the customer and the name lets one row in.
     *
     * @throws org.springframework.dao.DuplicateKeyException when this customer already sent a request under this name
     */
    public void start(String runId, int customerId, String key, String hash, String owner) {
        Timestamp now = Timestamp.from(Instant.now());
        this.jdbc.sql("""
                INSERT INTO asst_run (id, customer_id, status, state, owner, lease_until, attempts, created_at, updated_at,
                    request_key, request_hash)
                VALUES (?, ?, 'RUNNING', '', ?, ?, 1, ?, ?, ?, ?)""")
            .params(runId, customerId, owner, Timestamp.from(Instant.now().plus(this.lease)), now, now, key, hash)
            .update();
    }

    /**
     * The run that a customer's request under this name became, with the fingerprint of that request.
     *
     * @return the run, and the fingerprint as the second element
     */
    public Optional<Map.Entry<Kept, String>> byKey(int customerId, String key) {
        return this.jdbc.sql("SELECT id, request_hash FROM asst_run WHERE customer_id = ? AND request_key = ?")
            .params(customerId, key)
            .query((row, n) -> Map.entry(find(row.getString("id")).orElseThrow(), row.getString("request_hash")))
            .optional();
    }

    /**
     * Takes over one run whose owner has not written it for longer than its lease. For a request that asks again: it
     * finishes the run itself instead of waiting for the job.
     *
     * @return the run with its new owner; empty when its lease is not over, or another instance took it a moment ago
     */
    public Optional<Kept> takeOver(String runId, Instant now) {
        return this.together.execute(transaction -> {
            Optional<String> late = this.jdbc.sql("SELECT id FROM asst_run WHERE id = ? AND status = 'RUNNING' AND lease_until < ? FOR UPDATE SKIP LOCKED")
                .params(runId, Timestamp.from(now))
                .query(String.class)
                .optional();
            late.ifPresent(id -> this.jdbc.sql("UPDATE asst_run SET owner = ?, lease_until = ?, attempts = attempts + 1, updated_at = ? WHERE id = ?")
                .params(newOwner(), Timestamp.from(now.plus(this.lease)), Timestamp.from(now), id)
                .update());
            return late.map(id -> find(id).orElseThrow());
        });
    }

    public Optional<Kept> find(String runId) {
        return this.jdbc.sql("SELECT id, customer_id, status, state, owner, attempts, stop, answer FROM asst_run WHERE id = ?")
            .param(runId)
            .query((row, n) -> new Kept(row.getString("id"), row.getInt("customer_id"), row.getString("status"), row.getString("state"),
                    row.getString("owner"), row.getInt("attempts"), row.getString("stop"), row.getString("answer")))
            .optional();
    }

}
