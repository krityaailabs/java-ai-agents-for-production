package mobile.nimbus.assistant.meter;

import java.math.BigDecimal;
import java.util.Optional;

import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationFilter;
import mobile.nimbus.assistant.loop.ModelWire.Usage;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.EmptyUsage;
import org.springframework.ai.chat.observation.ChatModelObservationContext;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.embedding.observation.EmbeddingModelObservationContext;
import org.springframework.ai.openai.responses.OpenAiResponsesChatOptions;

/**
 * Prices every model call when it ends, ours, Spring AI's and LangChain4j's alike, the embedding calls too, and writes the price into
 * the call's observation: as an object for the meters, and as a key for the call's span. A
 * filter runs before any handler sees the end of the observation, so every handler finds it.
 */
public class CostFilter implements ObservationFilter {

    private final PriceList prices;

    public CostFilter(PriceList prices) {
        this.prices = prices;
    }

    @Override
    public Observation.Context map(Observation.Context context) {
        spendOf(context).ifPresent(spend -> {
            context.put(Spend.class, spend);
            TokenUse use = spend.use();
            context.addHighCardinalityKeyValue(io.micrometer.common.KeyValue.of("nimbus.cost.usd",
                    spend.priced() ? spend.dollars().toPlainString() : "unknown"));
            context.addHighCardinalityKeyValue(io.micrometer.common.KeyValue.of("nimbus.tokens.cached", String.valueOf(use.cached())));
            context.addHighCardinalityKeyValue(
                    io.micrometer.common.KeyValue.of("nimbus.tokens.cache_write", String.valueOf(use.write30m() + use.write12h())));
            context.addHighCardinalityKeyValue(io.micrometer.common.KeyValue.of("nimbus.tokens.reasoning", String.valueOf(use.reasoning())));
            if (context instanceof ModelCall || context instanceof LangChainCalls.Call) {
                // Spring AI writes these two for its own calls. Ours get the same names.
                context.addHighCardinalityKeyValue(io.micrometer.common.KeyValue.of("gen_ai.usage.input_tokens", String.valueOf(use.input())));
                context.addHighCardinalityKeyValue(io.micrometer.common.KeyValue.of("gen_ai.usage.output_tokens", String.valueOf(use.output())));
            }
        });
        return context;
    }

    Optional<Spend> spendOf(Observation.Context context) {
        if (context instanceof ModelCall call && call.reply() != null) {
            Usage usage = call.reply().usage();
            if (usage.details() == null) {
                // The provider never answered, or answered without counting anything. Nothing was billed.
                return Optional.empty();
            }
            String model = usage.model() == null ? call.requestModel() : usage.model();
            return Optional.of(spend(model, usage.tier(), TokenUse.of(usage.details())));
        }
        if (context instanceof ChatModelObservationContext call && call.getResponse() != null) {
            ChatResponseMetadata metadata = call.getResponse().getMetadata();
            if (!counted(metadata.getUsage())) {
                // Spring AI gives an answer without counts an empty usage, not none. A call we cannot price is not free.
                return Optional.empty();
            }
            ChatOptions options = call.getRequest().getOptions();
            String model = metadata.getModel() != null && !metadata.getModel().isEmpty() ? metadata.getModel()
                    : options == null ? null : options.getModel();
            // Spring AI 2.1.0 does not pass on the tier the provider used. The tier that was asked for is the best we know.
            String tier = options instanceof OpenAiResponsesChatOptions responses ? responses.getServiceTier() : null;
            return Optional.of(spend(model, tier, TokenUse.of(metadata.getUsage())));
        }
        if (context instanceof LangChainCalls.Call call && call.usage() != null) {
            // LangChain4j does not say which tier served the call; we never ask for one there.
            return Optional.of(spend(call.responseModel().equals("none") ? call.requestModel() : call.responseModel(), null, TokenUse.of(call.usage())));
        }
        if (context instanceof EmbeddingModelObservationContext call && call.getResponse() != null) {
            // The search for pieces of our rules turns the question into numbers: a call of its own, priced as input.
            String model = call.getResponse().getMetadata().getModel();
            if (model == null || model.isEmpty()) {
                model = call.getRequest().getOptions() == null ? null : call.getRequest().getOptions().getModel();
            }
            var usage = call.getResponse().getMetadata().getUsage();
            long input = usage == null || usage.getPromptTokens() == null ? 0 : usage.getPromptTokens();
            return Optional.of(spend(model, null, new TokenUse(input, 0, 0, 0, 0, 0)));
        }
        return Optional.empty();
    }

    private static boolean counted(org.springframework.ai.chat.metadata.Usage usage) {
        return usage != null && !(usage instanceof EmptyUsage);
    }

    private Spend spend(String model, String tier, TokenUse use) {
        String billedAt = tier == null || tier.equals("auto") ? "default" : tier;
        BigDecimal dollars = this.prices.dollars(model, billedAt, use).orElse(null);
        return new Spend(model, billedAt, use, dollars);
    }
}
