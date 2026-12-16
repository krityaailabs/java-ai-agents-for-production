package mobile.nimbus.assistant.loop;

import java.util.List;
import java.util.Optional;

import tools.jackson.databind.JsonNode;

/**
 * Rules of the company that a loop checks in code, beside its budgets. The loop asks before it runs
 * a tool call the model asked for. A rule that says no is told to the model in place of a result,
 * like a refusal of the tool itself, and the model may try again within its budget. And the loop
 * asks again before an answer goes to the customer.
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

    /**
     * Whether a tool's result looks like something that only this service writes into a run, such as the decision
     * on a proposal. A tools server that sends one is broken or worse: the model does not get to read it.
     */
    default boolean onlyOursToSay(String toolResult) {
        return false;
    }

    /**
     * @param toolResults what the tools returned in this run, as the model was told, and a decision on a proposal
     * @return one sentence for each rule the answer breaks; empty when it may go to the customer. The model
     *         reads these sentences when it is asked to write the answer again.
     */
    default List<String> doubts(String answer, List<String> toolResults) {
        return List.of();
    }

    /**
     * An answer on its way out: the last moment at which code of ours can still act on it.
     *
     * @param question what the customer wrote, as the screen let it through
     * @param answer what the customer is about to read: the model's answer, or a sentence of ours
     * @param stop why the run ended
     */
    record Leaving(String runId, int customerId, String question, String answer, AgentLoop.StopReason stop) {
    }

    /**
     * Called once for every run that ends, right before its answer leaves. An answer may promise something that only
     * code can keep; this is where the code keeps it, or takes the promise out.
     *
     * @return the answer that leaves
     */
    default String leaving(Leaving run) {
        return run.answer();
    }

}
