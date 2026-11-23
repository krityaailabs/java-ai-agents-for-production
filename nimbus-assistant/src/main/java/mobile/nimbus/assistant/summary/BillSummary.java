package mobile.nimbus.assistant.summary;

import java.math.BigDecimal;
import java.util.List;

/** What the screen shows next to the customer's bills. Every field is written by the model. */
public record BillSummary(String headline, Trend trend, List<UnusualCharge> unusualCharges, String nextStep) {

    public enum Trend {

        RISING, FALLING, STEADY

    }

    public record UnusualCharge(String period, String description, BigDecimal amount) {
    }
}
