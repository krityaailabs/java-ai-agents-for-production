package mobile.nimbus.assistant.meter;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationHandler;
import org.springframework.ai.chat.observation.ChatModelObservationContext;
import org.springframework.ai.embedding.observation.EmbeddingModelObservationContext;

/**
 * Counts the tokens and the dollars of every model call, by feature and by model. The meters
 * have only tags with a few values each: a feature, a model, a kind of token. Who asked, and
 * what was asked, belong in a trace, never in a tag.
 */
public class ModelMeter implements ObservationHandler<Observation.Context> {

    private final MeterRegistry meters;

    public ModelMeter(MeterRegistry meters) {
        this.meters = meters;
    }

    @Override
    public boolean supportsContext(Observation.Context context) {
        return context instanceof ModelCall || context instanceof ChatModelObservationContext
                || context instanceof EmbeddingModelObservationContext || context instanceof LangChainCalls.Call;
    }

    @Override
    public void onStop(Observation.Context context) {
        Spend spend = context.get(Spend.class);
        String feature = Tasks.task(context.getParentObservation()).map(Task::feature).orElse("none");
        if (spend == null) {
            // A call that timed out or failed says nothing of its tokens. The provider may still bill it.
            Counter.builder("nimbus.model.uncounted")
                .description("Model calls that ended without a count of their tokens. They may have been billed")
                .tags("feature", feature)
                .register(this.meters)
                .increment();
            return;
        }
        String model = spend.model() == null ? "unknown" : spend.model();
        TokenUse use = spend.use();
        count(feature, model, "input", use.ordinaryInput());
        count(feature, model, "cached", use.cached());
        count(feature, model, "cache_write", use.write30m() + use.write12h());
        count(feature, model, "output", use.visibleOutput());
        count(feature, model, "reasoning", use.reasoning());
        if (spend.priced()) {
            Counter.builder("nimbus.model.cost")
                .description("What model calls cost, in US dollars, at the prices of the price list")
                .baseUnit("usd")
                .tags("feature", feature, "model", model)
                .register(this.meters)
                .increment(spend.dollars().doubleValue());
        }
        else {
            // A call we cannot price is counted on its own. It is never counted as free.
            Counter.builder("nimbus.model.unpriced")
                .description("Model calls for which the price list has no price")
                .tags("feature", feature, "model", model)
                .register(this.meters)
                .increment();
        }
        Tasks.addToEveryCarrier(context, spend);
    }

    private void count(String feature, String model, String kind, long tokens) {
        Counter.builder("nimbus.model.tokens")
            .description("Tokens of model calls, by the kind the provider prices them as. The kinds do not overlap")
            .baseUnit("tokens")
            .tags("feature", feature, "model", model, "kind", kind)
            .register(this.meters)
            .increment(tokens);
    }
}
