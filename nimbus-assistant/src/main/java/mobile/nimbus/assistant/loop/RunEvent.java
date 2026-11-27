package mobile.nimbus.assistant.loop;

import java.util.List;

import mobile.nimbus.assistant.loop.AgentLoop.StopReason;

/**
 * Something that happened in a run, told while the run is going. Every event says when it
 * happened, in milliseconds from the start of the run. No event carries more of a tool result
 * than the record of a run does, and none carries an answer that was held back, only the
 * reasons: an event may travel further than the record of a run does.
 */
public sealed interface RunEvent {

    long atMillis();

    record Started(long atMillis, int customerId) implements RunEvent {
    }

    /**
     * A model call came back.
     *
     * @param what what the model did, or that the call failed
     */
    record ModelCalled(long atMillis, String what, int inputTokens, int outputTokens) implements RunEvent {
    }

    record ToolStarted(long atMillis, String name, String arguments) implements RunEvent {
    }

    /**
     * @param outcome the beginning of what the model was told
     * @param ran false when the tool was not run: the model had asked for exactly this before, or it
     *        made a second proposal in a request that may have one
     */
    record ToolFinished(long atMillis, String name, String arguments, String outcome, boolean ran) implements RunEvent {
    }

    /** The model answered, and the answer was not sent. */
    record AnswerHeldBack(long atMillis, List<String> doubts) implements RunEvent {
    }

    /** The run stopped to wait for a person's decision on what this tool call proposed. It has not ended. */
    record Paused(long atMillis, String tool, String arguments) implements RunEvent {
    }

    /**
     * The last event of a run that ended as a run.
     *
     * @param answer what the customer is told
     */
    record Stopped(long atMillis, StopReason stop, String answer) implements RunEvent {
    }

}
