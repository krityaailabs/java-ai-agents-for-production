package mobile.nimbus.assistant.letters;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.json.JsonMapper;

/**
 * One draft for one letter, whoever asks and however often. The first request for a letter claims
 * its row and runs the agent; every later request reads the row. A claim whose request died is
 * taken over once it is older than {@code stale}: a request that is still running after that long
 * may be paid for twice, so {@code stale} must be longer than the agent's own time budget.
 *
 * Times are kept as milliseconds since 1970 (UTC), so that no time zone of the database or of a
 * machine can make a claim look older or younger than it is.
 *
 * This is the idempotency key of lecture 17.10 with the mail gateway's name for the letter as the
 * key, and a fingerprint of what was asked (the customer and the question) beside it: the same
 * name for another request is refused, as 17.10 refuses the same key for another request.
 */
public class LetterRuns {

    static final JsonMapper JSON = JsonMapper.builder().build();

    /** What a request for a letter found: a claim of its own, a draft already written, or another request at work. */
    public sealed interface Claim {

        /** @param at the time of the claim, which tells it apart from a later claim on the same letter */
        record Mine(long at) implements Claim {
        }

        record Written(Draft draft) implements Claim {
        }

        record Running(Instant since) implements Claim {
        }

        /** The letter's name was used for another request: another customer or another question. */
        record Other(String letterId) implements Claim {
        }
    }

    private final JdbcClient jdbc;

    private final Duration stale;

    private final Clock clock;

    public LetterRuns(JdbcClient jdbc, Duration stale, Clock clock) {
        this.jdbc = jdbc;
        this.stale = stale;
        this.clock = clock;
    }

    /** @param fingerprint of what is asked for the letter; a request with another one is refused */
    public Claim claim(String letterId, String fingerprint) {
        long now = this.clock.millis();
        try {
            this.jdbc.sql("INSERT INTO asst_letter_draft (letter_id, status, started_ms, request_hash) VALUES (?, 'RUNNING', ?, ?)")
                .params(letterId, now, fingerprint).update();
            return new Claim.Mine(now);
        }
        catch (DuplicateKeyException taken) {
            // Somebody asked for this letter before. What they left decides.
        }
        record Row(String status, String draft, long startedMs, String requestHash) {
        }
        Optional<Row> row = this.jdbc.sql("SELECT status, draft, started_ms, request_hash FROM asst_letter_draft WHERE letter_id = ?")
            .param(letterId).query(Row.class).optional();
        if (row.isEmpty()) {
            // The claim was given back between our insert and our select. Ask again.
            return claim(letterId, fingerprint);
        }
        if (!fingerprint.equals(row.get().requestHash())) {
            return new Claim.Other(letterId);
        }
        if ("DONE".equals(row.get().status())) {
            return new Claim.Written(JSON.readValue(row.get().draft(), Draft.class).again());
        }
        long startedMs = row.get().startedMs();
        if (startedMs < now - this.stale.toMillis()) {
            // Only one of the requests that find the same old claim can move its time on.
            int taken = this.jdbc.sql("UPDATE asst_letter_draft SET started_ms = ? WHERE letter_id = ? AND status = 'RUNNING' AND started_ms = ?")
                .params(now, letterId, startedMs).update();
            if (taken == 1) {
                return new Claim.Mine(now);
            }
        }
        return new Claim.Running(Instant.ofEpochMilli(startedMs));
    }

    /**
     * Claims the letter, or, when another request is drafting it, waits at most {@code atMost} for
     * that draft. A request that had to wait never runs the agent itself, so that the wait and a run
     * of its own cannot add up to more than its caller waits: it gets the draft, or Running, at the
     * end of the wait or as soon as the claim is given back, since nobody is drafting the letter then.
     */
    public Claim claimOrWait(String letterId, String fingerprint, Duration atMost) throws InterruptedException {
        Claim claim = claim(letterId, fingerprint);
        if (!(claim instanceof Claim.Running running)) {
            return claim;
        }
        long until = this.clock.millis() + atMost.toMillis();
        while (this.clock.millis() < until) {
            Thread.sleep(200);
            Optional<String[]> row = this.jdbc.sql("SELECT status, draft FROM asst_letter_draft WHERE letter_id = ?")
                .param(letterId).query((rs, n) -> new String[] { rs.getString("status"), rs.getString("draft") }).optional();
            if (row.isEmpty()) {
                // The run gave its claim back: nobody is drafting the letter, so waiting longer cannot help.
                return running;
            }
            if ("DONE".equals(row.get()[0])) {
                return new Claim.Written(JSON.readValue(row.get()[1], Draft.class).again());
            }
        }
        return running;
    }

    /** The draft of a claim that is still the letter's. False when the claim was taken over: nothing was written. */
    public boolean written(Draft draft, Claim.Mine claim) {
        return this.jdbc.sql("UPDATE asst_letter_draft SET status = 'DONE', draft = ?, finished_ms = ? WHERE letter_id = ? AND status = 'RUNNING' AND started_ms = ?")
            .params(JSON.writeValueAsString(draft), this.clock.millis(), draft.letterId(), claim.at()).update() == 1;
    }

    /** The run failed: the next request for the letter may try again. A claim that was taken over is not ours to give back. */
    public void giveBack(String letterId, Claim.Mine claim) {
        this.jdbc.sql("DELETE FROM asst_letter_draft WHERE letter_id = ? AND status = 'RUNNING' AND started_ms = ?")
            .params(letterId, claim.at()).update();
    }
}
