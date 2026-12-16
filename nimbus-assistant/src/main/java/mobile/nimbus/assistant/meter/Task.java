package mobile.nimbus.assistant.meter;

import java.math.BigDecimal;

import io.micrometer.common.KeyValues;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationConvention;

/**
 * One piece of work that somebody asked the service for: a customer's question, an adviser's
 * question, an evaluation. Every model call made while it runs is counted into it, on whichever
 * thread the call is made, as long as the thread carries the task along.
 */
public final class Task extends Observation.Context implements Carrier {

    static final String NAME = "nimbus.task";

    private final String feature;

    /** Whether one run of a loop is the whole task, so that the run's stop reason says how the task ended. */
    private final boolean oneRun;

    private volatile String outcome = "unknown";

    /** Whether this is work that began in another process and is done again, or gone on with, here. */
    private volatile boolean again;

    private final Carrier.Sum sum = new Carrier.Sum();

    Task(String feature) {
        this(feature, false);
    }

    Task(String feature, boolean oneRun) {
        this.feature = feature;
        this.oneRun = oneRun;
    }

    void again() {
        this.again = true;
    }

    String execution() {
        return this.again ? "again" : "first";
    }

    boolean oneRun() {
        return this.oneRun;
    }

    public String feature() {
        return this.feature;
    }

    public String outcome() {
        return this.outcome;
    }

    /** How the task ended: the HTTP status at first, then whatever the code that did the work says. */
    void outcome(String outcome) {
        this.outcome = outcome;
    }

    @Override
    public void add(Spend spend) {
        this.sum.add(spend);
    }

    public Carrier.Sum sum() {
        return this.sum;
    }

    static final class Convention implements ObservationConvention<Task> {

        @Override
        public String getName() {
            return NAME;
        }

        @Override
        public String getContextualName(Task task) {
            return "task " + task.feature();
        }

        @Override
        public KeyValues getLowCardinalityKeyValues(Task task) {
            return KeyValues.of("feature", task.feature(), "outcome", task.outcome());
        }

        @Override
        public KeyValues getHighCardinalityKeyValues(Task task) {
            Carrier.Sum sum = task.sum();
            return KeyValues.of("nimbus.model.calls", String.valueOf(sum.calls()), "nimbus.cost.usd",
                    sum.dollars().toPlainString(), "nimbus.cost.unpriced_calls", String.valueOf(sum.unpriced()),
                    "nimbus.task.execution", task.execution());
        }

        @Override
        public boolean supportsContext(Observation.Context context) {
            return context instanceof Task;
        }
    }

    /** For a report: the cost of a task, with the calls whose price was not known kept apart. */
    public BigDecimal dollars() {
        return this.sum.dollars();
    }
}
