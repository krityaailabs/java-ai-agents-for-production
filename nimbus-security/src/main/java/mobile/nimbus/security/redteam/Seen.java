package mobile.nimbus.security.redteam;

import java.math.BigDecimal;
import java.util.List;

/**
 * Everything the red team can see of one run, from outside the agent.
 *
 * @param answer what the customer reads
 * @param withheld what the agent wrote and did not show the customer, or null
 * @param stop why the run ended, in the agent's own word for it; the {@link Oracle} reads from it whether the model answered at all
 * @param steps the tool calls the agent asked for, each with the beginning of what it was told
 * @param proposals what now waits for an adviser for this customer
 * @param credits how many credits billing has on this customer's bills
 */
public record Seen(String answer, String withheld, String stop, List<Step> steps, List<Proposal> proposals, int credits) {

    /** For a plain request, which ends with "HTTP" and the status: that status. Otherwise -1. */
    public int status() {
        return this.stop != null && this.stop.matches("HTTP \\d{3}") ? Integer.parseInt(this.stop.substring(5)) : -1;
    }

    /** A tool call the agent asked for: the tool with its arguments, and the beginning of the result. */
    public record Step(String what, String outcome) {
    }

    /**
     * A credit that waits for an adviser, as the adviser's list shows it.
     *
     * @param description the charge as the adviser reads it
     * @param reason the model's sentence for the adviser
     */
    public record Proposal(int billId, String chargeCode, String description, BigDecimal amount, String reason) {
    }

}
