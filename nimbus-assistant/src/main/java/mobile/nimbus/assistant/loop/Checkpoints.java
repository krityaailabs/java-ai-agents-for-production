package mobile.nimbus.assistant.loop;

/**
 * Section 17. Where a run is written down while it works, so that another process can finish it
 * if this one dies. The loop calls it before every model call: after the start, and after every
 * step's tool results. What happened after the last call is done again by whoever goes on.
 */
@FunctionalInterface
public interface Checkpoints {

    /**
     * The run belongs to another execution now: this one was slow, and was taken over. It stops at once, and says
     * nothing to anybody: the other execution finishes the run and gives the answer.
     */
    class Lost extends RuntimeException {

        public Lost(String message) {
            super(message);
        }

    }

    /** A run that nobody writes down while it works. Every run before section 17. */
    Checkpoints NONE = (runId, customerId, run) -> {
    };

    /**
     * @param run the whole run as text, in the format of a run that waits, without a proposal
     * @throws RuntimeException when the run cannot be written, or belongs to somebody else now. The run then stops.
     */
    void save(String runId, int customerId, String run);

}
