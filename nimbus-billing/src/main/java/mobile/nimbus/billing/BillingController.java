package mobile.nimbus.billing;

import java.util.List;

import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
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

    public BillingController(JdbcClient jdbc, RabbitTemplate rabbit) {
        this.jdbc = jdbc;
        this.rabbit = rabbit;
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
    public record Credit(int adjId, int blId, int lnNo, int amt, String rsn, String crtBy, String crtTs) {
    }

    public record NewCredit(int lnNo, int amt, String rsn, String crtBy) {
    }

    private static final String CREDIT_COLUMNS = "adj_id, bl_id, ln_no, amt, rsn, crt_by, crt_ts";

    /**
     * Writes a credit down. Billing checks that the line exists and that the credit is not larger
     * than the line. It does not ask who the caller is, and it does not look at earlier credits.
     */
    @PostMapping("/bills/{blId}/credits")
    public ResponseEntity<Credit> credit(@PathVariable int blId, @RequestBody NewCredit credit) {
        var line = this.jdbc.sql("SELECT amt FROM bl_ln WHERE bl_id = ? AND ln_no = ?")
            .params(blId, credit.lnNo())
            .query(Integer.class)
            .optional();
        if (line.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        if (credit.amt() < 1 || credit.amt() > line.get() || credit.rsn() == null || credit.rsn().isBlank()
                || credit.crtBy() == null || credit.crtBy().isBlank()) {
            return ResponseEntity.unprocessableEntity().build();
        }
        Credit written = this.jdbc
            .sql("INSERT INTO bl_adj (bl_id, ln_no, amt, rsn, crt_by, crt_ts) VALUES (?, ?, ?, ?, ?, now()) RETURNING "
                    + CREDIT_COLUMNS)
            .params(blId, credit.lnNo(), credit.amt(), credit.rsn(), credit.crtBy())
            .query(BillingController::toCredit)
            .single();
        this.rabbit.convertAndSend(BillingApplication.EXCHANGE, "bill.credited",
                "{\"blId\":" + blId + ",\"adjId\":" + written.adjId() + "}");
        return ResponseEntity.status(201).body(written);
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
                rs.getString("rsn"), rs.getString("crt_by"), rs.getTimestamp("crt_ts").toInstant().toString());
    }

    private static Bill toBill(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
        return new Bill(rs.getInt("bl_id"), rs.getInt("cust_id"), rs.getString("bl_prd"), rs.getInt("amt_due"),
                rs.getDate("due_dt").toString(), rs.getString("stat"));
    }
}
