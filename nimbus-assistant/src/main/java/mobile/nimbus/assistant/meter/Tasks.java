package mobile.nimbus.assistant.meter;

import java.util.Optional;
import java.util.function.Supplier;

import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import io.micrometer.observation.ObservationView;

/**
 * Finding the task and the carriers above an observation. Code that does the work but knows
 * nothing of meters, such as the agent loop, can say how a task ended through {@link #ended}.
 */
public final class Tasks {

    /** Set once at start by the meter configuration. Null where nobody measures, as in a unit test. */
    private static volatile ObservationRegistry registry;

    private Tasks() {
    }

    static void use(ObservationRegistry observations) {
        registry = observations;
    }

    static ObservationRegistry registry() {
        return registry;
    }

    /**
     * How a run of a loop ended, for the task of this thread. It is the task's outcome only where one
     * run is the whole task (nimbus.meter.one-run): a task that makes many runs, such as a comparison,
     * keeps the outcome of its request. Does nothing without a task.
     */
    public static void ended(String outcome) {
        ObservationRegistry observations = registry;
        if (observations != null) {
            task(observations.getCurrentObservation()).filter(Task::oneRun)
                .ifPresent(task -> task.outcome(outcome.toLowerCase(java.util.Locale.ROOT)));
        }
    }

    /**
     * Work that no request asked for, as a task of a feature: the job of section 17 that goes on with a
     * credit run whose process died. Without this its model calls would be priced under no feature. The
     * work is one run of a loop, so the run's stop reason is how the task ended. It is marked as a second
     * execution, on its span and on the meter of what a task costs, so that the cost of retries can be read.
     */
    public static <T> T asTask(String feature, Supplier<T> work) {
        ObservationRegistry observations = registry;
        if (observations == null) {
            return work.get();
        }
        var task = new Task(feature, true);
        task.again();
        Observation observation = Observation.createNotStarted(new Task.Convention(), () -> task, observations).start();
        try (Observation.Scope scope = observation.openScope()) {
            T value = work.get();
            if (task.outcome().equals("unknown")) {
                task.outcome("ok");
            }
            return value;
        }
        catch (RuntimeException | Error failed) {
            task.outcome("failed");
            observation.error(failed);
            throw failed;
        }
        finally {
            observation.stop();
        }
    }

    /** The nearest task at or above this observation. */
    static Optional<Task> task(ObservationView observation) {
        for (ObservationView at = observation; at != null; at = at.getContextView().getParentObservation()) {
            if (at.getContextView() instanceof Task task) {
                return Optional.of(task);
            }
        }
        return Optional.empty();
    }

    /** Every carrier at or above this context: tabs inside the task, and the task. */
    static void addToEveryCarrier(Observation.Context context, Spend spend) {
        for (ObservationView at = context.getParentObservation(); at != null; at = at.getContextView().getParentObservation()) {
            if (at.getContextView() instanceof Carrier carrier) {
                carrier.add(spend);
            }
        }
    }
}
