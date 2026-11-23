package mobile.nimbus.assistant.experiments;

import java.math.BigDecimal;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * What the provider charges, in US dollars per million tokens. Prices change, so they live in
 * configuration with the date they were read, not in code.
 *
 * @param inputPerMillion tokens sent that the provider had not seen before
 * @param cachedInputPerMillion tokens sent that the provider had cached
 * @param outputPerMillion tokens generated, including reasoning
 * @param asOf the date these prices were read from the provider's price list
 */
@ConfigurationProperties("nimbus.pricing")
public record Pricing(BigDecimal inputPerMillion, BigDecimal cachedInputPerMillion, BigDecimal outputPerMillion,
        String asOf) {
}
