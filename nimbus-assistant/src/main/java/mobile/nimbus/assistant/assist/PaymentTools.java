package mobile.nimbus.assistant.assist;

import mobile.nimbus.assistant.BillingClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Tools that change something in billing. Kept apart from the tools that only read. */
@Component
public class PaymentTools {

    private static final Logger log = LoggerFactory.getLogger(PaymentTools.class);

    private final BillingClient billing;

    private final boolean dryRun;

    public PaymentTools(BillingClient billing, @Value("${nimbus.assist.dry-run:false}") boolean dryRun) {
        this.billing = billing;
        this.dryRun = dryRun;
    }

    @Tool(description = "Record that a bill of the customer on the line has been paid in full.", requiresConfirmation = true)
    @Effect(SideEffect.CANNOT_BE_UNDONE)
    public String recordPayment(@ToolParam(description = "The id of the bill that was paid") int billId,
            ToolContext context) {
        int customerId = (Integer) context.getContext().get(BillingTools.CUSTOMER_ID);
        log.info("TOOL recordPayment(billId={}) for customer {}", billId, customerId);
        boolean theirs = this.billing.billById(billId).filter(owned -> owned.customerId() == customerId).isPresent();
        if (!theirs) {
            throw new ToolRefusal("This customer has no bill with id " + billId);
        }
        if (this.dryRun) {
            // Everything up to this point is real: the model, the proposal, the adviser's yes, the checks.
            log.info("DRY RUN  recordPayment(billId={}) would have been sent to billing", billId);
            return "Dry run: the payment for bill " + billId + " would have been recorded. Nothing was changed.";
        }
        return switch (this.billing.recordPayment(billId)) {
            case RECORDED -> "Payment recorded. Bill " + billId + " is now paid.";
            case ALREADY_PAID -> "Nothing was changed. Bill " + billId + " was already paid.";
            case NO_SUCH_BILL -> throw new ToolRefusal("This customer has no bill with id " + billId);
        };
    }
}
