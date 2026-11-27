package mobile.nimbus.assistant.credit;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import mobile.nimbus.assistant.loop.Parked;
import mobile.nimbus.assistant.loop.Parking;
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

    /**
     * One proposal.
     *
     * @param reference what the customer is given to ask again with. It is the name of the run.
     * @param request what the customer wrote
     * @param reason the model's sentence for the person who decides. It is the model's, and nobody has checked it.
     * @param chargeAmount the whole charge, as billing has it
     * @param amount what is proposed
     */
    public record Credit(String reference, int customerId, String request, int billId, String chargeCode,
            String description, BigDecimal chargeAmount, BigDecimal amount, String reason, String status, Instant since) {
    }

    private static final String COLUMNS = "id, customer_id, request, bill_id, charge_code, description, charge_amount, "
            + "amount, reason, status, created_at";

    private final JdbcClient jdbc;

    public Credits(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String park(Parked parked) {
        // What the tools server returned when it checked the proposal: the charge as billing has it.
        JsonNode checked = JSON.readTree(parked.proposal().checked());
        var one = new Credit(parked.runId(), parked.customerId(), parked.question(), checked.path("billId").asInt(),
                checked.path("chargeCode").asString(), checked.path("description").asString(),
                checked.path("chargeAmount").decimalValue().setScale(2), checked.path("amount").decimalValue().setScale(2),
                checked.path("reason").asString(), WAITING, Instant.now());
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

    /** Oldest first: whoever has waited longest is decided first. */
    public List<Credit> waiting() {
        return this.jdbc.sql("SELECT " + COLUMNS + " FROM asst_credit WHERE status = 'WAITING' ORDER BY created_at, id")
            .query(Credits::credit)
            .list();
    }

    public Optional<Credit> find(String reference) {
        return this.jdbc.sql("SELECT " + COLUMNS + " FROM asst_credit WHERE id = ?").param(reference).query(Credits::credit).optional();
    }

    /** The run of a proposal as it stopped: the text that the loop wrote when it handed the run over. */
    public Optional<String> runOf(String reference) {
        return this.jdbc.sql("SELECT run FROM asst_credit WHERE id = ?").param(reference).query(String.class).optional();
    }

    private static Credit credit(ResultSet row, int number) throws SQLException {
        return new Credit(row.getString("id"), row.getInt("customer_id"), row.getString("request"), row.getInt("bill_id"),
                row.getString("charge_code"), row.getString("description"), row.getBigDecimal("charge_amount"),
                row.getBigDecimal("amount"), row.getString("reason"), row.getString("status"),
                row.getTimestamp("created_at").toInstant());
    }

}
