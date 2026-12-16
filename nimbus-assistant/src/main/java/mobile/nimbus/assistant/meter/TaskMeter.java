package mobile.nimbus.assistant.meter;

import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationHandler;

/**
 * What one task cost, as a distribution by feature and by how the task ended. It is kept in
 * millionths of a US dollar, not in dollars: Micrometer counts a value into its buckets as a whole
 * number, rounded up, so in dollars every task would land above the last bucket. The buckets run up
 * to a cent, because that is where our tasks are. A task with a
 * model call that had no price is tagged priced=no: its cost is too low, and a panel or an alert
 * that reads the cost leaves it out.
 */
public class TaskMeter implements ObservationHandler<Task> {

    static final double[] BUCKETS = { 50, 100, 200, 500, 1_000, 2_000, 5_000, 10_000 };

    private final MeterRegistry meters;

    public TaskMeter(MeterRegistry meters) {
        this.meters = meters;
    }

    @Override
    public boolean supportsContext(Observation.Context context) {
        return context instanceof Task;
    }

    @Override
    public void onStop(Task task) {
        DistributionSummary.builder("nimbus.task.cost")
            .description("What one task cost in model calls, in millionths of a US dollar")
            .baseUnit("microusd")
            .serviceLevelObjectives(BUCKETS)
            .tags("feature", task.feature(), "outcome", task.outcome(), "priced", task.sum().unpriced() == 0 ? "yes" : "no",
                    "execution", task.execution())
            .register(this.meters)
            .record(task.dollars().movePointRight(6).doubleValue());
    }
}
