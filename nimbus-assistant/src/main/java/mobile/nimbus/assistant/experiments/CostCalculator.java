package mobile.nimbus.assistant.experiments;

import java.math.BigDecimal;

import org.springframework.stereotype.Component;

/** Turns token counts into money. */
@Component
public class CostCalculator {

    private static final BigDecimal MILLION = BigDecimal.valueOf(1_000_000);

    private final Pricing pricing;

    public CostCalculator(Pricing pricing) {
        this.pricing = pricing;
    }

    /**
     * @param inputTokens everything sent, including the cached part
     * @param cachedTokens the part of the input charged at the cached price
     * @param outputTokens everything generated, including reasoning
     * @return the cost of the call in US dollars
     */
    public BigDecimal dollars(long inputTokens, long cachedTokens, long outputTokens) {
        BigDecimal fresh = this.pricing.inputPerMillion().multiply(BigDecimal.valueOf(inputTokens - cachedTokens));
        BigDecimal cached = this.pricing.cachedInputPerMillion().multiply(BigDecimal.valueOf(cachedTokens));
        BigDecimal output = this.pricing.outputPerMillion().multiply(BigDecimal.valueOf(outputTokens));
        return fresh.add(cached).add(output).divide(MILLION);
    }

    public String pricesAsOf() {
        return this.pricing.asOf();
    }
}
