package mobile.nimbus.assistant.meter;

import java.util.Collection;
import java.util.function.Supplier;

import io.micrometer.common.KeyValues;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationConvention;
import io.micrometer.observation.ObservationRegistry;

/**
 * A tool call of the hand-written loop, as an observation: a span in a trace and a timer by
 * tool. Spring AI observes the tool calls of its own loop; nobody observes ours. The arguments
 * and the result are not written into it: they are the customer's data.
 */
public final class ToolCalls {

    static final String NAME = "nimbus.tool.call";

    private ToolCalls() {
    }

    public static final class Call extends Observation.Context {

        private final String tool;

        Call(String tool) {
            this.tool = tool;
        }

        public String tool() {
            return this.tool;
        }
    }

    static final class Convention implements ObservationConvention<Call> {

        @Override
        public String getName() {
            return NAME;
        }

        @Override
        public String getContextualName(Call call) {
            return "tool " + call.tool();
        }

        @Override
        public KeyValues getLowCardinalityKeyValues(Call call) {
            return KeyValues.of("tool", call.tool());
        }

        @Override
        public boolean supportsContext(Observation.Context context) {
            return context instanceof Call;
        }
    }

    private static final Convention CONVENTION = new Convention();

    /**
     * Runs one tool call inside its observation. Without a registry, as in a unit test, it just runs it.
     *
     * @param tool the name the model asked for
     * @param offered the names of the tools there are. Any other name is the model's own, or what a
     *        customer talked it into: it becomes "unknown", never a tag value or a span name
     */
    public static <T> T observed(String tool, Collection<String> offered, Supplier<T> call) {
        ObservationRegistry registry = Tasks.registry();
        if (registry == null) {
            return call.get();
        }
        String named = offered.contains(tool) ? tool : UNKNOWN;
        return Observation.createNotStarted(CONVENTION, () -> new Call(named), registry).observe(call);
    }

    static final String UNKNOWN = "unknown";
}
