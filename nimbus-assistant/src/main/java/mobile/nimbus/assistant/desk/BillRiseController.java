package mobile.nimbus.assistant.desk;

import java.util.List;

import mobile.nimbus.assistant.BillingClient;
import mobile.nimbus.assistant.BillingClient.Bill;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** "Why is this bill higher?" for the adviser's screen. The customer comes from the screen, not from a model. */
@RestController
public class BillRiseController {

    /**
     * @param answer what the adviser can read out
     * @param rise the figures behind it, for the screen to show
     */
    public record RiseAnswer(String answer, BillRise rise) {
    }

    private final BillingClient billing;

    public BillRiseController(BillingClient billing) {
        this.billing = billing;
    }

    /** No model call. Two bills are fetched and compared. */
    @GetMapping("/customers/{customerId}/bill-rise")
    public ResponseEntity<RiseAnswer> billRise(@PathVariable int customerId) {
        List<Bill> bills = this.billing.lastBills(customerId, 2);
        if (bills.size() < 2) {
            return ResponseEntity.notFound().build();
        }
        BillRise rise = BillRise.between(bills.get(0), bills.get(1));
        return ResponseEntity.ok(new RiseAnswer(rise.inWords(), rise));
    }
}
