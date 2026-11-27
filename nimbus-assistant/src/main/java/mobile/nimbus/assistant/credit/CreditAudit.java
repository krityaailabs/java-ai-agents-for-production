package mobile.nimbus.assistant.credit;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * The audit trail of the credits: for each proposal, everything that happened to it, in order,
 * with who did it. Entries are added and never changed. Each entry holds a fingerprint of itself
 * and of the entry before it, so an entry that somebody changes afterwards no longer fits the next one.
 */
@Component
public class CreditAudit {

    private static final Logger log = LoggerFactory.getLogger(CreditAudit.class);

    /**
     * One thing that happened to one proposal.
     *
     * @param at when, as text. It is a part of the fingerprint exactly as it is written here.
     * @param actor who did it: a part of this service, or a person as the advisers' screen named them
     * @param detail what exactly, as JSON
     * @param previous the fingerprint of the entry before this one; empty for the first
     * @param hash the fingerprint of this entry
     */
    public record Entry(String reference, int seq, String at, String event, String actor, String detail, String previous,
            String hash) {
    }

    private final JdbcClient jdbc;

    public CreditAudit(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Adds an entry to the trail of one proposal. Call it inside the transaction that makes the
     * change it describes: then there is no change without its entry, and no entry without its change.
     */
    public void append(String reference, String event, String actor, String detail, Instant at) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            // Outside a transaction the lock below would end at once, and the entry would not go with its change.
            throw new IllegalStateException("An entry of the trail is written in the transaction of the change it describes");
        }
        // One writer at a time for each proposal: the row of the proposal is locked until the transaction ends.
        this.jdbc.sql("SELECT id FROM asst_credit WHERE id = ? FOR UPDATE").param(reference).query(String.class).single();
        if (at == null) {
            throw new IllegalArgumentException("An entry needs a time");
        }
        Optional<Entry> last = this.jdbc.sql("SELECT * FROM asst_credit_audit WHERE credit_id = ? ORDER BY seq DESC LIMIT 1")
            .param(reference)
            .query(CreditAudit::entry)
            .optional();
        int seq = last.map(Entry::seq).orElse(0) + 1;
        String previous = last.map(Entry::hash).orElse("");
        String written = at.truncatedTo(ChronoUnit.MILLIS).toString();
        String hash = fingerprint(previous, reference, seq, written, event, actor, detail);
        this.jdbc.sql("""
                INSERT INTO asst_credit_audit (credit_id, seq, happened_at, event, actor, detail, previous, hash)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)""")
            .params(reference, seq, written, event, actor, detail, previous, hash)
            .update();
        // The proposal itself says where its trail ends. Cutting entries off the end then shows, like changing one.
        this.jdbc.sql("UPDATE asst_credit SET trail_entries = ?, trail_hash = ? WHERE id = ?").params(seq, hash, reference).update();
        // The fingerprint also goes to the log, which is kept somewhere else than the table: once the entry is committed,
        // so that a decision that was rolled back leaves no line for an entry that never existed.
        String line = "AUDIT %s %d %s by %s %s".formatted(reference, seq, event, actor, hash);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                log.info(line);
            }
        });
    }

    /** The trail of one proposal, oldest first. */
    public List<Entry> of(String reference) {
        return this.jdbc.sql("SELECT * FROM asst_credit_audit WHERE credit_id = ? ORDER BY seq")
            .param(reference)
            .query(CreditAudit::entry)
            .list();
    }

    /**
     * Works every fingerprint of a trail out again.
     *
     * @return the number of the first entry that does not fit or is missing, or nothing when the whole trail is there and fits
     */
    public Optional<Integer> firstBroken(String reference) {
        String previous = "";
        int expected = 1;
        for (Entry entry : of(reference)) {
            boolean fits = entry.seq() == expected && entry.previous().equals(previous) && entry.hash()
                .equals(fingerprint(previous, entry.reference(), entry.seq(), entry.at(), entry.event(), entry.actor(), entry.detail()));
            if (!fits) {
                return Optional.of(expected);
            }
            previous = entry.hash();
            expected++;
        }
        // Every entry that is there fits. Is the last of them the one that the proposal says is its last?
        String end = this.jdbc.sql("SELECT trail_hash FROM asst_credit WHERE id = ?").param(reference).query(String.class).optional().orElse(null);
        return previous.equals(end == null ? "" : end) ? Optional.empty() : Optional.of(expected);
    }

    static String fingerprint(String previous, String reference, int seq, String at, String event, String actor, String detail) {
        // As a JSON array, so that no text can be moved from one field into the next without changing the fingerprint.
        String entry = Credits.JSON.createArrayNode().add(previous).add(reference).add(seq).add(at).add(event).add(actor).add(detail).toString();
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(entry.getBytes(StandardCharsets.UTF_8)));
        }
        catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static Entry entry(java.sql.ResultSet row, int number) throws java.sql.SQLException {
        return new Entry(row.getString("credit_id"), row.getInt("seq"), row.getString("happened_at"), row.getString("event"),
                row.getString("actor"), row.getString("detail"), row.getString("previous"), row.getString("hash"));
    }

}
