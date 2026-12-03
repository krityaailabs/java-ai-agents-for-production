package mobile.nimbus.lines;

import java.time.Duration;

/**
 * What the rest of this service may ask about a customer's line. This interface and the types
 * it returns are the only public types of the package besides its configuration. The classes
 * that talk to the old systems are not public, so nothing outside can learn their words.
 */
public interface Lines {

    /** Asks about the customer's line. It always answers, and never throws: a failure of an old system is an answer too. */
    default LineAnswer of(int customerId) {
        return of(customerId, null);
    }

    /**
     * The same, for a caller that says how long it waits. The answer comes within that wait, or
     * within the package's own deadline when that is shorter.
     *
     * @param callerWaits how long the caller waits, from now; null when it has not said
     */
    LineAnswer of(int customerId, Duration callerWaits);

}
