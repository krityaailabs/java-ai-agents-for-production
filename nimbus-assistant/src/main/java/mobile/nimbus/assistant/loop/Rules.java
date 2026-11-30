package mobile.nimbus.assistant.loop;

import java.util.Optional;

import tools.jackson.databind.JsonNode;

/**
 * Rules of the company that a loop checks in code, beside its budgets. The loop asks before it runs
 * a tool call the model asked for. A rule that says no is told to the model in place of a result,
 * like a refusal of the tool itself, and the model may try again within its budget.
 */
public interface Rules {

    /** For a loop that checks nothing but its budgets. */
    Rules NONE = new Rules() {
    };

    /**
     * A call that may not run.
     *
     * @param told the sentence the model is told instead of a result
     * @param found what the person who decides on this run should know about it; null for nothing. The loop keeps it in
     *        the run, so it is written down with the run and goes with a proposal.
     */
    record Refused(String told, String found) {
    }

    /**
     * @param arguments what the model sent, already parsed
     * @param customerId who is asking, from our own request
     * @return empty when the call may run
     */
    default Optional<Refused> beforeCall(String tool, JsonNode arguments, int customerId) {
        return Optional.empty();
    }

}
