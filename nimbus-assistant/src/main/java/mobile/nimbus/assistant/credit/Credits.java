package mobile.nimbus.assistant.credit;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import mobile.nimbus.assistant.loop.Parked;
import mobile.nimbus.assistant.loop.Parking;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The proposals for a credit, each with the run that made it. A run of the credit agent that has
 * made a proposal is handed over to this class, and waits here as a row in the database: a
 * restart loses nothing, and every instance of the service sees the same rows.
 */
@Component
public class Credits implements Parking {

    static final JsonMapper JSON = JsonMapper.builder().build();

    public static final String WAITING = "WAITING";

    public static final String APPROVED = "APPROVED";

    public static final String REJECTED = "REJECTED";

    public static final String EXPIRED = "EXPIRED";

    /** Approved, and written into billing. */
    public static final String APPLIED = "APPLIED";

    /** Approved, and then turned down by the tools server: the bill had changed while the proposal waited, for example. */
    public static final String REFUSED = "REFUSED";

    /**
     * One proposal.
     *
     * @param reference what the customer is given to ask again with. It is the name of the run.
     * @param request what the customer wrote
     * @param reason the model's sentence for the person who decides. It is the model's, and nobody has checked it.
     * @param chargeAmount the whole charge, as billing has it
     * @param amount what is proposed
     * @param decidedBy who decided, as the advisers' screen said. Null while nobody has.
     * @param decidedNote the sentence that came with the decision
     * @param sameCharge how many other proposals for the same charge of the same bill are waiting or were approved
     * @param appliedNote why the tools server turned an approved proposal down; otherwise null
     * @param answer what the customer was told in the end; null until then
     */
    public record Credit(String reference, int customerId, String request, int billId, String chargeCode,
            String description, BigDecimal chargeAmount, BigDecimal amount, String reason, String status, Instant since,
            String decidedBy, String decidedNote, Instant decidedAt, int sameCharge, String appliedNote, String answer) {
    }

    private static final String COLUMNS = "id, customer_id, request, bill_id, charge_code, description, charge_amount, "
            + "amount, reason, status, created_at";

    /** The columns of one proposal, and beside them how many other live proposals are for the same charge. */
    private static final String SELECT = "SELECT " + COLUMNS + ", decided_by, decided_note, decided_at, applied_note, answer, "
            + "(SELECT COUNT(*) FROM asst_credit other WHERE other.bill_id = one.bill_id AND other.charge_code = one.charge_code "
            + "AND other.id <> one.id AND other.status NOT IN ('REJECTED', 'EXPIRED')) AS same_charge FROM asst_credit one ";

    private final JdbcClient jdbc;

    private final Duration expireAfter;

    public Credits(JdbcClient jdbc, @Value("${nimbus.credits.expire-after}") Duration expireAfter) {
        this.jdbc = jdbc;
        this.expireAfter = expireAfter;
    }

    @Override
    public String park(Parked parked) {
        // What the tools server returned when it checked the proposal: the charge as billing has it.
        JsonNode checked = JSON.readTree(parked.proposal().checked());
        var one = new Credit(parked.runId(), parked.customerId(), parked.question(), checked.path("billId").asInt(),
                checked.path("chargeCode").asString(), checked.path("description").asString(),
                checked.path("chargeAmount").decimalValue().setScale(2), checked.path("amount").decimalValue().setScale(2),
                checked.path("reason").asString(), WAITING, Instant.now(), null, null, null, 0, null, null);
        this.jdbc.sql("INSERT INTO asst_credit (" + COLUMNS + ", run) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")
            .params(one.reference(), one.customerId(), one.request(), one.billId(), one.chargeCode(), one.description(),
                    one.chargeAmount(), one.amount(), one.reason(), one.status(), Timestamp.from(one.since()), parked.run())
            .update();
        return meanwhile(one);
    }

    /** What the customer is told while a proposal waits. Written by us, from what billing has, and not by the model. */
    static String meanwhile(Credit one) {
        return "I have asked an adviser to decide on a credit of ₹%s for the charge \"%s\" on bill %d. Nothing has been changed yet. Your reference is %s."
            .formatted(one.amount().toPlainString(), one.description(), one.billId(), one.reference());
    }

    /**
     * What the customer is told about a proposal, whatever has become of it. Every sentence is ours.
     * It is what the customer reads until the model has written an answer, and when the model cannot.
     */
    static String sentence(Credit one) {
        String what = "a credit of ₹%s for the charge \"%s\" on bill %d".formatted(one.amount().toPlainString(),
                one.description(), one.billId());
        return switch (one.status()) {
            case WAITING -> meanwhile(one);
            // Approved, and billing has not confirmed it. It may be written already: the answer can have been lost.
            case APPROVED -> "An adviser has approved " + what + ". It is being applied: it will show on your next bill, "
                    + "or an adviser will get back to you.";
            case APPLIED -> "An adviser has approved " + what + ". It will show on your next bill.";
            case REFUSED -> "An adviser approved " + what + ", but it could not be applied. An adviser will get back to you.";
            case REJECTED -> "An adviser has looked at your request for " + what + " and decided against it: " + one.decidedNote();
            case EXPIRED -> "Nobody decided in time on your request for " + what + ". Nothing was changed. Please ask again.";
            default -> throw new IllegalStateException("A proposal with the status " + one.status());
        };
    }

    /** Oldest first: whoever has waited longest is decided first. */
    public List<Credit> waiting() {
        return this.jdbc.sql(SELECT + "WHERE one.status = 'WAITING' ORDER BY one.created_at, one.id").query(Credits::credit).list();
    }

    public Optional<Credit> find(String reference) {
        return this.jdbc.sql(SELECT + "WHERE one.id = ?").param(reference).query(Credits::credit).optional();
    }

    /**
     * Tries to be the one decision on a proposal. The database changes the row for exactly one
     * caller, however many advisers press a button at the same moment, and on however many
     * instances of the service. A proposal whose time is up cannot be decided any more.
     *
     * @param by who decides, as the advisers' screen says
     * @param note the sentence that goes with the decision
     * @return true for the one caller whose decision it now is
     */
    public boolean decide(String reference, boolean approve, String by, String note, Instant now) {
        return this.jdbc.sql("""
                UPDATE asst_credit SET status = ?, decided_by = ?, decided_note = ?, decided_at = ?
                WHERE id = ? AND status = 'WAITING' AND created_at > ?""")
            .params(approve ? APPROVED : REJECTED, by, note, Timestamp.from(now), reference,
                    Timestamp.from(now.minus(this.expireAfter)))
            .update() == 1;
    }

    /**
     * Notes what came of an approved proposal at billing: APPLIED, or REFUSED with the reason. Only
     * an approved proposal can become either, and only once.
     */
    public boolean settled(String reference, String status, String note, Instant now) {
        return this.jdbc.sql("UPDATE asst_credit SET status = ?, applied_note = ?, applied_at = ? WHERE id = ? AND status = 'APPROVED'")
            .params(status, note, Timestamp.from(now), reference)
            .update() == 1;
    }

    /**
     * Writes down what the customer is told in the end, once. The run is deleted in the same
     * statement: it holds the customer's whole conversation, and from here on nobody needs it.
     *
     * @return true for the one caller whose answer it now is
     */
    public boolean answered(String reference, String answer, Instant now) {
        return this.jdbc.sql("""
                UPDATE asst_credit SET answer = ?, answered_at = ?, run = ''
                WHERE id = ? AND answer IS NULL AND status IN ('APPLIED', 'REFUSED', 'REJECTED')""")
            .params(answer, Timestamp.from(now), reference)
            .update() == 1;
    }

    /**
     * Closes every proposal that has waited longer than a proposal may. The same condition as in
     * the decision, the other way round: a proposal is decided or it expires, never both.
     *
     * @return how many were closed
     */
    public int expire(Instant now) {
        return this.jdbc.sql("UPDATE asst_credit SET status = 'EXPIRED' WHERE status = 'WAITING' AND created_at <= ?")
            .param(Timestamp.from(now.minus(this.expireAfter)))
            .update();
    }

    /** The run of a proposal as it stopped: the text that the loop wrote when it handed the run over. */
    public Optional<String> runOf(String reference) {
        return this.jdbc.sql("SELECT run FROM asst_credit WHERE id = ?").param(reference).query(String.class).optional();
    }

    private static Credit credit(ResultSet row, int number) throws SQLException {
        return new Credit(row.getString("id"), row.getInt("customer_id"), row.getString("request"), row.getInt("bill_id"),
                row.getString("charge_code"), row.getString("description"), row.getBigDecimal("charge_amount"),
                row.getBigDecimal("amount"), row.getString("reason"), row.getString("status"),
                row.getTimestamp("created_at").toInstant(), row.getString("decided_by"), row.getString("decided_note"),
                row.getTimestamp("decided_at") == null ? null : row.getTimestamp("decided_at").toInstant(),
                row.getInt("same_charge"), row.getString("applied_note"), row.getString("answer"));
    }

}
