package mobile.nimbus.assistant.experiments;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;

import org.junit.jupiter.api.Test;

class CostCalculatorTest {

    private final CostCalculator calculator = new CostCalculator(
            new Pricing(new BigDecimal("0.10"), new BigDecimal("0.01"), new BigDecimal("0.50"), "2026-11-22"));

    @Test
    void aMillionOfEachKindCostsItsListPrice() {
        assertThat(this.calculator.dollars(1_000_000, 0, 0)).isEqualByComparingTo("0.10");
        assertThat(this.calculator.dollars(1_000_000, 1_000_000, 0)).isEqualByComparingTo("0.01");
        assertThat(this.calculator.dollars(0, 0, 1_000_000)).isEqualByComparingTo("0.50");
    }

    @Test
    void cachedTokensAreChargedOnceAtTheCachedPriceNotTwice() {
        // 1,000 sent, 600 of them cached: 400 at the full price and 600 at the cached price.
        assertThat(this.calculator.dollars(1_000, 600, 0)).isEqualByComparingTo("0.000046");
    }
}
