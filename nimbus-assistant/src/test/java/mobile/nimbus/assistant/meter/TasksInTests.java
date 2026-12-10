package mobile.nimbus.assistant.meter;

import io.micrometer.observation.ObservationRegistry;

/** For a test of another package: the registry in which tasks are opened, as the meter configuration sets it at start. */
public final class TasksInTests {

    private TasksInTests() {
    }

    /** Sets the registry, and returns the one that was there. It is held for the whole JVM: put it back. */
    public static ObservationRegistry use(ObservationRegistry observations) {
        ObservationRegistry before = Tasks.registry();
        Tasks.use(observations);
        return before;
    }
}
