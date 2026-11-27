package mobile.nimbus.assistant.loop;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import mobile.nimbus.assistant.loop.AgentLoop.Run;
import mobile.nimbus.assistant.loop.AgentLoop.Step;
import mobile.nimbus.assistant.loop.AgentLoop.StopReason;
import mobile.nimbus.assistant.loop.ModelWire.Reply;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;

/**
 * Everything one run knows, in one object: who asked, what has been said, what it has cost,
 * and what happened. The loop reads it and writes to it. Nothing about a run is kept anywhere
 * else, so a run can be built by hand in a test, and looked at when it has stopped.
 */
final class RunState {

    private static final Logger log = LoggerFactory.getLogger(AgentLoop.class);

    final int customerId;

    /** When the run began, on the JDK's nanosecond clock. */
    final long started;

    /** Everything said so far, oldest first: the question, the model's own items, the tool results. */
    final List<JsonNode> conversation = new ArrayList<>();

    /** Every tool call of this run, as name and arguments, with how often the model has asked for it. */
    final Map<String, Integer> asked = new HashMap<>();

    /** What the tools returned in this run. The final answer is checked against it. */
    final List<String> toolResults = new ArrayList<>();

    /** True once a tool could not fetch what it was asked for. The answer is then an apology, not an answer. */
    boolean withoutData;

    /** The model's last reply, for as long as nothing has been done about it. Null when the model is to be called next. */
    Reply reply;

    /** What is doubtful in the model's answer. Null until the answer has been checked; empty when nothing is. */
    List<String> doubts;

    /**
     * False when the answer has something in it that the model gets no second try at: a web address
     * that is not ours. An amount is a slip. An address is what an attack looks like.
     */
    boolean repairable = true;

    /** How often a held-back answer has gone back to the model in this run. */
    int repairs;

    /** True once the model has asked for the same thing more often than it may. */
    boolean repeated;

    /** The input tokens of the last model call. The next call sends everything again, so it costs at least as much. */
    int lastInput;

    int modelCalls;

    int toolCalls;

    int inputTokens;

    int outputTokens;

    private final List<Step> steps = new ArrayList<>();

    RunState(int customerId, String question, long started) {
        this.customerId = customerId;
        this.started = started;
        this.conversation.add(ModelWire.userMessage(question));
    }

    long millis() {
        return (System.nanoTime() - this.started) / 1_000_000;
    }

    int tokens() {
        return this.inputTokens + this.outputTokens;
    }

    /** Counts one model call, whatever came of it, and keeps the reply for the next move. */
    void modelCall(Reply reply) {
        this.reply = reply;
        this.modelCalls++;
        this.lastInput = reply.usage().inputTokens();
        this.inputTokens += reply.usage().inputTokens();
        this.outputTokens += reply.usage().outputTokens();
        String what = reply.failed() ? "failed with status " + reply.status()
                : reply.toolCalls().isEmpty() ? "answered in words"
                        : "asked for " + reply.toolCalls().size() + " tool call(s)";
        this.steps.add(new Step(millis(), "model", what, reply.usage().inputTokens(), reply.usage().outputTokens(), null));
    }

    /**
     * Counts one tool call that the model asked for.
     *
     * @param ran false when the tool was not run, because the model had asked for exactly this before
     * @param atMillis when the call was done, counted from the start of the run
     */
    void toolCall(String name, String arguments, String result, boolean ran, long atMillis) {
        this.toolCalls += ran ? 1 : 0;
        this.steps.add(new Step(atMillis, "tool", name + arguments, 0, 0,
                result.length() <= 60 ? result : result.substring(0, 57) + "..."));
    }

    /** Puts into the trace that an answer was held back, and why. What the model wrote is not in it. */
    void heldBack(List<String> doubts) {
        String why = String.join(" ", doubts);
        this.steps.add(new Step(millis(), "check", "answer held back", 0, 0, why.length() <= 60 ? why : why.substring(0, 57) + "..."));
    }

    /** The one place that knows how a run ends. */
    Run end(String answer, StopReason stop, String withheld) {
        // One line for every run, whatever became of it. This is the line an operator searches for.
        log.info("LOOP run for customer {}: {} after {} model calls, {} tool calls, {} tokens, {} ms", this.customerId,
                stop, this.modelCalls, this.toolCalls, tokens(), millis());
        return new Run(answer, stop, this.modelCalls, this.toolCalls, this.inputTokens, this.outputTokens, millis(),
                withheld, List.copyOf(this.steps));
    }

}
