package mobile.nimbus.assistant.meter;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

import mobile.nimbus.assistant.experiments.CostCalculator;
import mobile.nimbus.assistant.experiments.Pricing;
import org.junit.jupiter.api.Test;

/**
 * The five-turn conversation that section 1 priced, recorded then, priced again: by section 1's
 * calculator, which has no price for a cache write, and by the price list of section 23.
 */
class SectionOneConversationTest {

    static final List<String> TURNS = List.of("s01-12-bd7051fd7e3ab323.json", "s01-13-213cb43585af90b9.json",
            "s01-14-fc5b2ae8a6423c0d.json", "s01-15-30464ab87bd6469d.json", "s01-16-6fbdbc9a00c2de95.json");

    static TokenUse all() throws Exception {
        long input = 0, cached = 0, write = 0, output = 0, reasoning = 0;
        for (String turn : TURNS) {
            TokenUse one = TokenUse.of(PriceListTest.usageOf(turn));
            input += one.input();
            cached += one.cached();
            write += one.write30m();
            output += one.output();
            reasoning += one.reasoning();
        }
        return new TokenUse(input, cached, write, 0, output, reasoning);
    }

    @Test
    void theConversationWroteToTheCacheOnEveryTurn() throws Exception {
        TokenUse use = all();

        assertThat(use).isEqualTo(new TokenUse(7042, 5483, 1544, 0, 1082, 785));
    }

    @Test
    void withTheWritesPricedItCostsFivePerCentMoreAndCachingSavesLess() throws Exception {
        TokenUse use = all();
        var sectionOne = new CostCalculator(new Pricing(new BigDecimal("0.10"), new BigDecimal("0.01"), new BigDecimal("0.50"),
                "2026-11-22"));

        BigDecimal asSectionOne = sectionOne.dollars(use.input(), use.cached(), use.output());
        BigDecimal asBilled = PriceListTest.PRICES.dollars("gpt-6-luna", "default", use).orElseThrow();
        BigDecimal withoutCache = PriceListTest.PRICES
            .dollars("gpt-6-luna", "default", new TokenUse(use.input(), 0, 0, 0, use.output(), use.reasoning()))
            .orElseThrow();

        assertThat(asSectionOne).isEqualByComparingTo("0.00075173");
        assertThat(asBilled).isEqualByComparingTo("0.00079033");
        assertThat(withoutCache).isEqualByComparingTo("0.0012452");
        assertThat(percent(BigDecimal.ONE.subtract(asSectionOne.divide(withoutCache, 6, RoundingMode.HALF_UP)))).isEqualTo("39.6");
        assertThat(percent(BigDecimal.ONE.subtract(asBilled.divide(withoutCache, 6, RoundingMode.HALF_UP)))).isEqualTo("36.5");
    }

    static String percent(BigDecimal share) {
        return share.multiply(BigDecimal.valueOf(100)).setScale(1, RoundingMode.HALF_UP).toPlainString();
    }
}
