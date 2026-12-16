package mobile.nimbus.assistant.meter;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * What the provider charges, in US dollars per million tokens, for each model and each kind of
 * token, as read from its price page on one date. Prices change: a price list without a date is
 * a guess, so the date is part of the list, and every report that uses it prints it.
 *
 * @param asOf the date on which the prices were read
 * @param models the prices of each model, by the name the provider gives it
 * @param tiers what a service tier does to every price: 1 for the standard tier
 */
@ConfigurationProperties("nimbus.prices")
public record PriceList(String asOf, Map<String, Price> models, Map<String, BigDecimal> tiers) {

    private static final BigDecimal MILLION = BigDecimal.valueOf(1_000_000);

    private static final Pattern DATED = Pattern.compile("-\\d{4}-\\d{2}-\\d{2}$");

    public PriceList {
        models = models == null ? Map.of() : Map.copyOf(models);
        tiers = tiers == null ? Map.of() : Map.copyOf(tiers);
        models.forEach((model, price) -> {
            if (!price.complete()) {
                // At the start, with the name in it, and not as a NullPointerException inside the first customer's call.
                throw new IllegalArgumentException("nimbus.prices.models." + model + " needs all five prices: input, cached-input, "
                        + "cache-write30m, cache-write12h, output (0 for a kind the model does not have; a name with a dot goes in [...])");
            }
        });
    }

    /**
     * US dollars per million tokens of each kind. A cache write is priced instead of ordinary
     * input, not on top of it.
     */
    public record Price(BigDecimal input, BigDecimal cachedInput, BigDecimal cacheWrite30m, BigDecimal cacheWrite12h,
            BigDecimal output) {

        boolean complete() {
            return this.input != null && this.cachedInput != null && this.cacheWrite30m != null && this.cacheWrite12h != null
                    && this.output != null;
        }
    }

    /**
     * @param model the model as the provider named it in its answer. A dated snapshot, such as
     *        gpt-6-luna-2026-05-18, has the price of the model it is a snapshot of.
     * @param tier the service tier the provider says it used; null for the standard one
     * @return nothing when the list has no price for the model or the tier: a cost we do not know
     *         is not zero
     */
    public Optional<BigDecimal> dollars(String model, String tier, TokenUse use) {
        Optional<Price> price = price(model);
        BigDecimal factor = this.tiers.get(tier == null ? "default" : tier);
        if (price.isEmpty() || factor == null) {
            return Optional.empty();
        }
        Price p = price.get();
        BigDecimal perMillion = p.input().multiply(BigDecimal.valueOf(use.ordinaryInput()))
            .add(p.cachedInput().multiply(BigDecimal.valueOf(use.cached())))
            .add(p.cacheWrite30m().multiply(BigDecimal.valueOf(use.write30m())))
            .add(p.cacheWrite12h().multiply(BigDecimal.valueOf(use.write12h())))
            .add(p.output().multiply(BigDecimal.valueOf(use.output())));
        return Optional.of(perMillion.multiply(factor).divide(MILLION));
    }

    Optional<Price> price(String model) {
        if (model == null) {
            return Optional.empty();
        }
        // The model itself, or a dated snapshot of it. Another model whose name begins the same way is another price.
        String undated = DATED.matcher(model).replaceFirst("");
        return Optional.ofNullable(this.models.get(undated));
    }
}
