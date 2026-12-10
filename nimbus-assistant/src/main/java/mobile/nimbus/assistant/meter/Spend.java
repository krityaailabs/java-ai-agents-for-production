package mobile.nimbus.assistant.meter;

import java.math.BigDecimal;

/**
 * What one model call used, and what it cost.
 *
 * @param model the model that answered
 * @param tier the service tier the call was billed at
 * @param use the tokens, by kind
 * @param dollars the cost in US dollars; null when the price list has no price for this model or tier
 */
public record Spend(String model, String tier, TokenUse use, BigDecimal dollars) {

    public boolean priced() {
        return this.dollars != null;
    }
}
