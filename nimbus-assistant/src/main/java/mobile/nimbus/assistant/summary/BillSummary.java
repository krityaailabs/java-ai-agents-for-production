package mobile.nimbus.assistant.summary;

import java.math.BigDecimal;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonPropertyDescription;

/**
 * What the screen shows next to the customer's bills. Every field is written by the model, and
 * every description below is sent to the model as part of the request.
 */
public record BillSummary(
        @JsonPropertyDescription("One plain sentence the adviser can read at a glance. No markdown.") String headline,
        @JsonPropertyDescription("RISING or FALLING if the newest bill total differs from the one before it, otherwise STEADY.") Trend trend,
        @JsonPropertyDescription("Every bill line that is not the monthly plan and not tax. Empty if there are none.") List<UnusualCharge> unusualCharges,
        @JsonPropertyDescription("One short action for the adviser, or an empty string if nothing needs doing.") String nextStep) {

    /** A reply that leaves the list out still gives us a list. */
    public BillSummary {
        unusualCharges = unusualCharges == null ? List.of() : List.copyOf(unusualCharges);
    }

    public enum Trend {

        RISING, FALLING, STEADY

    }

    public record UnusualCharge(@JsonPropertyDescription("Billing period of the bill, as YYYY-MM") String period,
            @JsonPropertyDescription("The description of the line, copied exactly from the bill") String description,
            @JsonPropertyDescription("The amount of the line in rupees, copied from the bill") BigDecimal amount) {
    }
}
