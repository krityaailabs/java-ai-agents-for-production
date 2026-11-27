package mobile.nimbus.assistant.loop;

import java.util.List;

import mobile.nimbus.assistant.loop.AgentLoop.StopReason;
import tools.jackson.databind.JsonNode;

/**
 * What a run can do next. There are six moves and no others: the compiler holds the loop to
 * this list, so a new move cannot be added here and forgotten there.
 */
sealed interface Move {

    /** Send the conversation to the model. */
    record CallModel() implements Move {
    }

    /** Run what the model asked for, and tell it the results. */
    record RunTools(List<JsonNode> calls) implements Move {
    }

    /** The model has answered in words. Decide whether the customer may read them. */
    record CheckAnswer(String text) implements Move {
    }

    /** The answer was held back. Tell the model why, and let it write the answer once more. */
    record Repair(List<String> doubts) implements Move {
    }

    /** A proposal is waiting for a person. Hand the run over to wherever it waits, and stop working on it. */
    record Pause(Proposal proposal) implements Move {
    }

    /**
     * Stop.
     *
     * @param answer what the customer is told
     * @param withheld what the model wrote, when it is not shown; otherwise null
     */
    record Finish(String answer, StopReason stop, String withheld) implements Move {
    }

}
