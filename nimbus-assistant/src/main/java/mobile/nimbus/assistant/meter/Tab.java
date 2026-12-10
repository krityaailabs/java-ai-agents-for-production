package mobile.nimbus.assistant.meter;

import java.util.function.Supplier;

import io.micrometer.common.KeyValues;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationConvention;
import io.micrometer.observation.ObservationRegistry;

/**
 * A running total around part of a task: one answer of an evaluation, one question of a call.
 * Every model call made inside it, on this thread or on a thread that carries it, is added up.
 */
public final class Tab extends Observation.Context implements Carrier {

    static final String NAME = "nimbus.tab";

    private final String name;

    private final Carrier.Sum sum = new Carrier.Sum();

    private Tab(String name) {
        this.name = name;
    }

    @Override
    public void add(Spend spend) {
        this.sum.add(spend);
    }

    public Carrier.Sum sum() {
        return this.sum;
    }

    /** What a piece of work returned, and what its model calls used. */
    public record Kept<T>(T value, Carrier.Sum sum) {
    }

    /** Runs the work inside a tab of this name, and returns its result with the total. */
    public static <T> Kept<T> keep(ObservationRegistry registry, String name, Supplier<T> work) {
        var tab = new Tab(name);
        T value = Observation.createNotStarted(CONVENTION, () -> tab, registry).observe(work);
        return new Kept<>(value, tab.sum());
    }

    private static final Convention CONVENTION = new Convention();

    static final class Convention implements ObservationConvention<Tab> {

        @Override
        public String getName() {
            return NAME;
        }

        @Override
        public String getContextualName(Tab tab) {
            return "tab " + tab.name;
        }

        @Override
        public KeyValues getLowCardinalityKeyValues(Tab tab) {
            return KeyValues.of("tab", tab.name);
        }

        @Override
        public boolean supportsContext(Observation.Context context) {
            return context instanceof Tab;
        }
    }
}
