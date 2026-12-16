package mobile.nimbus.assistant.meter;

import java.util.Optional;

import com.openai.core.JsonField;
import com.openai.models.responses.ResponseUsage;
import dev.langchain4j.model.openai.OpenAiTokenUsage;
import dev.langchain4j.model.output.TokenUsage;
import org.springframework.ai.chat.metadata.Usage;
import tools.jackson.databind.JsonNode;

/**
 * The tokens of one model call, split the way the provider prices them. The parts do not
 * overlap: ordinary input, cache reads and cache writes add up to the input; visible output
 * and reasoning add up to the output.
 *
 * @param input everything sent, all kinds together, as the provider counted it
 * @param cached the part of the input read from the provider's cache
 * @param write30m the part of the input written to the cache for at least 30 minutes
 * @param write12h the part of the input written to the cache for at least 12 hours
 * @param output everything generated, reasoning included
 * @param reasoning the part of the output that nobody reads
 */
public record TokenUse(long input, long cached, long write30m, long write12h, long output, long reasoning) {

    public static final TokenUse NONE = new TokenUse(0, 0, 0, 0, 0, 0);

    /** Input that was neither read from the cache nor written to it. */
    public long ordinaryInput() {
        return Math.max(0, this.input - this.cached - this.write30m - this.write12h);
    }

    /** Output that somebody can read: the answer, or the tool calls. */
    public long visibleOutput() {
        return Math.max(0, this.output - this.reasoning);
    }

    /**
     * From the provider's usage object, as our hand-written loop receives it. A write without the
     * split by lifetime is counted as a 30-minute write, the provider's default.
     */
    public static TokenUse of(JsonNode usage) {
        if (usage == null || usage.isMissingNode() || usage.isNull()) {
            return NONE;
        }
        JsonNode in = usage.path("input_tokens_details");
        long writes = in.path("cache_write_tokens").asLong(0);
        JsonNode split = in.path("cache_write_tokens_details");
        long write12h = split.path("ttl_12h_tokens").asLong(0);
        long write30m = split.has("ttl_30m_tokens") ? split.path("ttl_30m_tokens").asLong(0) : Math.max(0, writes - write12h);
        return new TokenUse(usage.path("input_tokens").asLong(0), in.path("cached_tokens").asLong(0), write30m, write12h,
                usage.path("output_tokens").asLong(0), usage.path("output_tokens_details").path("reasoning_tokens").asLong(0));
    }

    /**
     * From Spring AI's usage. The portable part has the input, the output, the cache reads and the
     * cache writes. The reasoning and the lifetime of the writes are only in the provider's own
     * object, which the Responses model of Spring AI 2.1.0 keeps as the native usage.
     */
    public static TokenUse of(Usage usage) {
        if (usage == null) {
            return NONE;
        }
        long input = value(usage.getPromptTokens());
        long output = value(usage.getCompletionTokens());
        long cached = value(usage.getCacheReadInputTokens());
        long writes = value(usage.getCacheWriteInputTokens());
        if (usage.getNativeUsage() instanceof ResponseUsage provider) {
            Optional<ResponseUsage.InputTokensDetails> in = provider._inputTokensDetails().asKnown();
            long write12h = in.flatMap(details -> details._cacheWriteTokensDetails().asKnown())
                .map(split -> known(split._ttl12hTokens()))
                .orElse(0L);
            // The provider's own count of the 30-minute writes, when it sends one.
            long write30m = in.flatMap(details -> details._cacheWriteTokensDetails().asKnown())
                .flatMap(split -> split._ttl30mTokens().asKnown())
                .orElse(Math.max(0, writes - write12h));
            long reasoning = provider._outputTokensDetails().asKnown().map(details -> known(details._reasoningTokens())).orElse(0L);
            return new TokenUse(input, cached, write30m, write12h, output, reasoning);
        }
        return new TokenUse(input, cached, writes, 0, output, 0);
    }

    /**
     * The counts of a call that LangChain4j made. It passes on one number for cache writes; our
     * calls never ask for the longer retention, so they are writes for 30 minutes.
     */
    public static TokenUse of(TokenUsage usage) {
        long input = value(usage.inputTokenCount());
        long output = value(usage.outputTokenCount());
        if (usage instanceof OpenAiTokenUsage provider) {
            var in = provider.inputTokensDetails();
            var out = provider.outputTokensDetails();
            return new TokenUse(input, in == null ? 0 : value(in.cachedTokens()), in == null ? 0 : value(in.cacheWriteTokens()), 0,
                    output, out == null ? 0 : value(out.reasoningTokens()));
        }
        return new TokenUse(input, 0, 0, 0, output, 0);
    }

    private static long value(Number number) {
        return number == null ? 0 : number.longValue();
    }

    private static long known(JsonField<Long> field) {
        return field.asKnown().orElse(0L);
    }
}
