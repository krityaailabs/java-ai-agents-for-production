package mobile.nimbus.billing;

import java.util.List;

import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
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

    private static Bill toBill(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
        return new Bill(rs.getInt("bl_id"), rs.getInt("cust_id"), rs.getString("bl_prd"), rs.getInt("amt_due"),
                rs.getDate("due_dt").toString(), rs.getString("stat"));
    }
}
