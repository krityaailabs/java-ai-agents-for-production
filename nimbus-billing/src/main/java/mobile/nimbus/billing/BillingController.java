package mobile.nimbus.billing;

import java.util.List;

import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class BillingController {

    /** amtDue is in minor units (paise). stat is U, P or D. */
    public record Bill(int blId, int custId, String blPrd, int amtDue, String dueDt, String stat) {
    }

    public record BillLine(int lnNo, String chrgCd, String dscr, int amt) {
    }

    public record BillDetail(Bill hdr, List<BillLine> lns) {
    }

    private static final String BILL_COLUMNS = "bl_id, cust_id, bl_prd, amt_due, due_dt, stat";

    private final JdbcClient jdbc;

    private final RabbitTemplate rabbit;

    private final Outbox outbox;

    public BillingController(JdbcClient jdbc, RabbitTemplate rabbit, Outbox outbox) {
        this.jdbc = jdbc;
        this.rabbit = rabbit;
        this.outbox = outbox;
    }

    /** Newest billing period first. */
    @GetMapping("/customers/{custId}/bills")
    public List<Bill> billsFor(@PathVariable int custId) {
        return this.jdbc.sql("SELECT " + BILL_COLUMNS + " FROM bl_hdr WHERE cust_id = ? ORDER BY bl_prd DESC")
            .param(custId)
            .query(BillingController::toBill)
            .list();
    }

    @GetMapping("/bills/{blId}")
    public ResponseEntity<BillDetail> bill(@PathVariable int blId) {
        var header = this.jdbc.sql("SELECT " + BILL_COLUMNS + " FROM bl_hdr WHERE bl_id = ?")
            .param(blId)
            .query(BillingController::toBill)
            .optional();
        if (header.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        var lines = this.jdbc.sql("SELECT ln_no, chrg_cd, dscr, amt FROM bl_ln WHERE bl_id = ? ORDER BY ln_no")
            .param(blId)
            .query((rs, row) -> new BillLine(rs.getInt("ln_no"), rs.getString("chrg_cd"), rs.getString("dscr"),
                    rs.getInt("amt")))
            .list();
        return ResponseEntity.ok(new BillDetail(header.get(), lines));
    }

    /** Marks the bill paid and tells the rest of Nimbus through the broker. */
    @PostMapping("/bills/{blId}/payments")
    public ResponseEntity<Void> pay(@PathVariable int blId) {
        int updated = this.jdbc.sql("UPDATE bl_hdr SET stat = 'P' WHERE bl_id = ? AND stat <> 'P'")
            .param(blId)
            .update();
        if (updated == 0) {
            return ResponseEntity.status(409).build();
        }
        this.rabbit.convertAndSend(BillingApplication.EXCHANGE, "bill.paid", "{\"blId\":" + blId + "}");
        return ResponseEntity.accepted().build();
    }

    /** A credit against one charge line. amt is in paise. crtBy is the name the caller gave. */
    public record Credit(int adjId, int blId, int lnNo, int amt, String rsn, String crtBy, String crtTs, String ref) {
    }

    /**
     * @param ref the caller's own name for this credit. A caller that is not sure whether a credit
     *        was written sends it again under the same name.
     */
    public record NewCredit(int lnNo, int amt, String rsn, String crtBy, String ref) {
    }

    private static final String CREDIT_COLUMNS = "adj_id, bl_id, ln_no, amt, rsn, crt_by, crt_ts, ref";

    /**
     * Writes a credit down, once for each reference: 201 when it was written now, 200 with the
     * credit as it is when the same reference was written before. Billing checks that the line
     * exists, and that all credits on the line together are not more than the line. It does not
     * ask who the caller is.
     */
    @PostMapping("/bills/{blId}/credits")
    @Transactional
    public ResponseEntity<Credit> credit(@PathVariable int blId, @RequestBody NewCredit credit) {
        // The line is locked until this transaction ends. Two credits for one line are written one after the other,
        // and the second one sees the first when it adds them up.
        var line = this.jdbc.sql("SELECT amt FROM bl_ln WHERE bl_id = ? AND ln_no = ? FOR UPDATE")
            .params(blId, credit.lnNo())
            .query(Integer.class)
            .optional();
        if (line.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        if (credit.amt() < 1 || credit.amt() > line.get() || credit.rsn() == null || credit.rsn().isBlank()
                || credit.crtBy() == null || credit.crtBy().isBlank() || credit.ref() == null || credit.ref().isBlank()
                // Longer than its column is refused here, with an answer that says "your request", and not by the database.
                || credit.rsn().length() > 200 || credit.crtBy().length() > 80 || credit.ref().length() > 64) {
            return ResponseEntity.unprocessableEntity().build();
        }
        // The credits on this line under other references, and those written before credits had one (their ref is NULL,
        // and "ref <> ?" would leave them out). A second try of this one is answered below, from its row.
        int credited = this.jdbc.sql("SELECT COALESCE(SUM(amt), 0) FROM bl_adj WHERE bl_id = ? AND ln_no = ? AND ref IS DISTINCT FROM ?")
            .params(blId, credit.lnNo(), credit.ref())
            .query(Integer.class)
            .single();
        if (credited + credit.amt() > line.get()) {
            return ResponseEntity.unprocessableEntity().build();
        }
        // One statement. When the reference is already there, nothing is inserted and nothing comes back.
        var now = this.jdbc
            .sql("INSERT INTO bl_adj (bl_id, ln_no, amt, rsn, crt_by, crt_ts, ref) VALUES (?, ?, ?, ?, ?, now(), ?) "
                    + "ON CONFLICT (ref) DO NOTHING RETURNING " + CREDIT_COLUMNS)
            .params(blId, credit.lnNo(), credit.amt(), credit.rsn(), credit.crtBy(), credit.ref())
            .query(BillingController::toCredit)
            .optional();
        if (now.isEmpty()) {
            Credit earlier = this.jdbc.sql("SELECT " + CREDIT_COLUMNS + " FROM bl_adj WHERE ref = ?")
                .param(credit.ref())
                .query(BillingController::toCredit)
                .single();
            // The same reference for another credit is a mistake of the caller's, and is not answered with somebody else's credit.
            boolean same = earlier.blId() == blId && earlier.lnNo() == credit.lnNo() && earlier.amt() == credit.amt();
            return same ? ResponseEntity.ok(earlier) : ResponseEntity.status(409).build();
        }
        Credit written = now.get();
        // Section 17: the message is a row in the same transaction as the credit. The relay sends it once both are committed.
        this.outbox.add("bill.credited", "{\"blId\":" + blId + ",\"adjId\":" + written.adjId() + "}");
        return ResponseEntity.status(201).body(written);
    }

    /**
     * Section 17. What a caller sends to take back a credit.
     *
     * @param ref the caller's own name for the reversal. The same name twice is the same reversal, and is written once.
     */
    public record Reversal(String rsn, String crtBy, String ref) {
    }

    /**
     * Takes back the credit that the caller wrote under {@code creditRef}: a row of the opposite amount, on the same line,
     * which says which credit it takes back. Nothing is deleted. 201 when it was written now; 200 with the reversal as it
     * is when the same reversal reference was written before; 404 when this bill has no credit under that reference;
     * 409 when that credit was taken back already under another reference, or the reversal reference names something else.
     */
    @PostMapping("/bills/{blId}/credits/{creditRef}/reversal")
    @Transactional
    public ResponseEntity<Credit> reverse(@PathVariable int blId, @PathVariable String creditRef, @RequestBody Reversal reversal) {
        if (reversal.rsn() == null || reversal.rsn().isBlank() || reversal.rsn().length() > 200 || reversal.crtBy() == null
                || reversal.crtBy().isBlank() || reversal.crtBy().length() > 80 || reversal.ref() == null || reversal.ref().isBlank()
                || reversal.ref().length() > 64) {
            return ResponseEntity.unprocessableEntity().build();
        }
        var credit = this.jdbc.sql("SELECT " + CREDIT_COLUMNS + " FROM bl_adj WHERE bl_id = ? AND ref = ? AND amt > 0")
            .params(blId, creditRef)
            .query(BillingController::toCredit)
            .optional();
        if (credit.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        // The line is locked, as for a credit: what is credited on it changes, and is added up by the next credit.
        this.jdbc.sql("SELECT amt FROM bl_ln WHERE bl_id = ? AND ln_no = ? FOR UPDATE").params(blId, credit.get().lnNo())
            .query(Integer.class).single();
        // One statement. A second try under the same reference, or a second reversal of the same credit, inserts nothing.
        var now = this.jdbc
            .sql("INSERT INTO bl_adj (bl_id, ln_no, amt, rsn, crt_by, crt_ts, ref, rev_of) VALUES (?, ?, ?, ?, ?, now(), ?, ?) "
                    + "ON CONFLICT DO NOTHING RETURNING " + CREDIT_COLUMNS)
            .params(blId, credit.get().lnNo(), -credit.get().amt(), reversal.rsn(), reversal.crtBy(), reversal.ref(), credit.get().adjId())
            .query(BillingController::toCredit)
            .optional();
        if (now.isEmpty()) {
            // The same reference for the same credit gets what was written then. Anything else is a conflict.
            return this.jdbc.sql("SELECT " + CREDIT_COLUMNS + " FROM bl_adj WHERE ref = ? AND rev_of = ?")
                .params(reversal.ref(), credit.get().adjId())
                .query(BillingController::toCredit)
                .optional()
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.status(409).build());
        }
        this.outbox.add("bill.credit-reversed", "{\"blId\":" + blId + ",\"adjId\":" + now.get().adjId() + ",\"reverses\":"
                + credit.get().adjId() + "}");
        return ResponseEntity.status(201).body(now.get());
    }

    /** Oldest first. */
    @GetMapping("/bills/{blId}/credits")
    public List<Credit> credits(@PathVariable int blId) {
        return this.jdbc.sql("SELECT " + CREDIT_COLUMNS + " FROM bl_adj WHERE bl_id = ? ORDER BY adj_id")
            .param(blId)
            .query(BillingController::toCredit)
            .list();
    }

    private static Credit toCredit(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
        return new Credit(rs.getInt("adj_id"), rs.getInt("bl_id"), rs.getInt("ln_no"), rs.getInt("amt"),
                rs.getString("rsn"), rs.getString("crt_by"), rs.getTimestamp("crt_ts").toInstant().toString(), rs.getString("ref"));
    }

    private static Bill toBill(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
        return new Bill(rs.getInt("bl_id"), rs.getInt("cust_id"), rs.getString("bl_prd"), rs.getInt("amt_due"),
                rs.getDate("due_dt").toString(), rs.getString("stat"));
    }
}
