package mobile.nimbus.assistant.meter;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import mobile.nimbus.assistant.meter.PriceList.Price;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

/** The price of real recorded calls, worked out by hand in each test's comment. */
class PriceListTest {

    static final PriceList PRICES = new PriceList("2026-12-02",
            Map.of("gpt-6-luna", new Price(new BigDecimal("0.10"), new BigDecimal("0.01"), new BigDecimal("0.125"),
                    new BigDecimal("0.25"), new BigDecimal("0.50")),
                    "text-embedding-3-small", new Price(new BigDecimal("0.02"), BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                            BigDecimal.ZERO)),
            Map.of("default", BigDecimal.ONE, "flex", new BigDecimal("0.5")));

    static JsonNode usageOf(String recording) throws Exception {
        return JsonMapper.builder().build()
            .readTree(Files.readString(Path.of("src/main/resources/replay/" + recording)))
            .path("response").path("body").path("usage");
    }

    @Test
    void aFirstLongPromptIsWrittenToTheCacheAndCostsMoreThanItsTokensAtTheInputPrice() throws Exception {
        // 1,066 in, of which 1,063 written for 30 minutes; 56 out.
        // 3 x 0.10 + 1,063 x 0.125 + 56 x 0.50 = 0.3 + 132.875 + 28 = 161.175 per million.
        TokenUse use = TokenUse.of(usageOf("s14-26-0a2b9fa6ba27bdb7.json"));

        assertThat(use).isEqualTo(new TokenUse(1066, 0, 1063, 0, 56, 0));
        assertThat(PRICES.dollars("gpt-6-luna", "default", use)).hasValueSatisfying(dollars -> assertThat(dollars).isEqualByComparingTo("0.000161175"));
    }

    @Test
    void theSecondCallOfAConversationReadsWhatTheFirstWrote() throws Exception {
        // 1,182 in: 1,144 read from the cache, 35 written, 3 ordinary; 17 out.
        // 3 x 0.10 + 1,144 x 0.01 + 35 x 0.125 + 17 x 0.50 = 0.3 + 11.44 + 4.375 + 8.5 = 24.615 per million.
        TokenUse use = TokenUse.of(usageOf("s05-10-de345988300ef805.json"));

        assertThat(use.ordinaryInput()).isEqualTo(3);
        assertThat(PRICES.dollars("gpt-6-luna", "default", use)).hasValueSatisfying(dollars -> assertThat(dollars).isEqualByComparingTo("0.000024615"));
    }

    @Test
    void reasoningIsPartOfTheOutputAndPricedAsOutput() throws Exception {
        // 1,584 in: 1,277 read, 304 written, 3 ordinary; 183 out, of which 67 reasoning.
        TokenUse use = TokenUse.of(usageOf("s07-15-336de9346da16c4f.json"));

        assertThat(use.reasoning()).isEqualTo(67);
        assertThat(use.visibleOutput()).isEqualTo(116);
        // 0.3 + 12.77 + 38 + 91.5 = 142.57 per million
        assertThat(PRICES.dollars("gpt-6-luna", "default", use)).hasValueSatisfying(dollars -> assertThat(dollars).isEqualByComparingTo("0.00014257"));
    }

    @Test
    void aDatedNameOfTheModelHasThePriceOfTheModel() {
        TokenUse use = new TokenUse(1_000_000, 0, 0, 0, 0, 0);

        assertThat(PRICES.dollars("gpt-6-luna-2026-05-18", "default", use)).hasValueSatisfying(dollars -> assertThat(dollars).isEqualByComparingTo("0.10"));
        assertThat(PRICES.dollars("gpt-6-lunatic", "default", use)).isEmpty();
        assertThat(PRICES.dollars("gpt-6-luna-mini", "default", use)).isEmpty();
    }

    @Test
    void aTierChangesEveryPriceAndAnUnknownTierIsNotPriced() {
        TokenUse use = new TokenUse(1_000_000, 0, 0, 0, 1_000_000, 0);

        assertThat(PRICES.dollars("gpt-6-luna", "flex", use)).hasValueSatisfying(dollars -> assertThat(dollars).isEqualByComparingTo("0.300"));
        assertThat(PRICES.dollars("gpt-6-luna", "scale", use)).isEmpty();
        assertThat(PRICES.dollars("gpt-6-terra", "default", use)).isEmpty();
    }

    @Test
    void aWriteKeptForTwelveHoursCostsTwiceAWriteKeptForThirtyMinutes() {
        // 1,000 in: 600 written for 12 hours, 300 written for 30 minutes, 100 ordinary; nothing out.
        // 100 x 0.10 + 300 x 0.125 + 600 x 0.25 = 10 + 37.5 + 150 = 197.5 per million.
        TokenUse use = new TokenUse(1000, 0, 300, 600, 0, 0);
        assertThat(PRICES.dollars("gpt-6-luna", "default", use)).hasValueSatisfying(dollars -> assertThat(dollars).isEqualByComparingTo("0.0001975"));
    }

    @Test
    void aModelWithAPriceMissingStopsTheStartAndIsNamed() {
        var half = new Price(new BigDecimal("0.10"), null, null, null, new BigDecimal("0.50"));

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> new PriceList("2026-12-02", Map.of("gpt-6-luna", half), Map.of()))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("gpt-6-luna");
    }

    @Test
    void writesWithoutTheSplitAreNeverCountedBelowZero() {
        JsonNode usage = JsonMapper.builder().build().readTree("""
                {"input_tokens": 100, "input_tokens_details": {"cache_write_tokens_details": {"ttl_12h_tokens": 40}}, "output_tokens": 1}""");

        assertThat(TokenUse.of(usage)).isEqualTo(new TokenUse(100, 0, 0, 40, 1, 0));
    }

    /** A request may ask for the tier "auto": the provider then chooses, and without its answer we take the standard price. */
    @Test
    void theTierAutoIsPricedAsTheStandardOne() {
        var call = new ModelCall("gpt-6-luna");
        call.reply(new mobile.nimbus.assistant.loop.ModelWire.Reply(200, java.util.List.of(), new mobile.nimbus.assistant.loop.ModelWire.Usage(0, 0,
                JsonMapper.builder().build().readTree("{\"input_tokens\": 1000, \"output_tokens\": 100}"), "gpt-6-luna", "auto"), null));

        Spend spend = new CostFilter(PRICES).spendOf(call).orElseThrow();

        assertThat(spend.priced()).isTrue();
        // 1,000 x 0.10 + 100 x 0.50 = 150 per million
        assertThat(spend.dollars()).isEqualByComparingTo("0.00015");
    }
}
