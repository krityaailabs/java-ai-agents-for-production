package mobile.nimbus.assistant.loop;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import mobile.nimbus.assistant.assist.ToolRefusal;
import mobile.nimbus.assistant.loop.ModelWire.Reply;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * The agent loop, written by hand: call the model; if it asks for tools, run them and tell
 * it the results; call it again; stop when it answers in words, or when a budget is used up.
 */
@Component
public class AgentLoop {

    private static final Logger log = LoggerFactory.getLogger(AgentLoop.class);

    static final String SYSTEM = """
            You answer questions from a Nimbus Mobile customer about their own bills, in the self-service app. \
            Nobody checks your answer before the customer reads it. \
            Answer only from what the tools return. Amounts are in Indian rupees; write them with the rupee sign. \
            If the tools cannot answer the question, say that you will pass it on to an adviser. \
            Reply in at most three short sentences, with no markdown.""";

    /** What the customer is told when the loop stops without an answer from the model. */
    static final String HANDED_OVER = "I could not finish answering this, so I have passed your question on to an "
            + "adviser. You do not need to ask again.";

    /** Why a run ended. Only the first value means that the model answered. */
    public enum StopReason {

        ANSWERED, STEP_BUDGET, TOKEN_BUDGET, TIME_BUDGET

    }

    /**
     * What one question came to.
     *
     * @param stop why the loop ended
     */
    public record Run(String answer, StopReason stop, int modelCalls, int toolCalls, int inputTokens, int outputTokens,
            long millis) {
    }

    private final Model model;

    private final List<Tool> tools;

    private final Budget budget;

    public AgentLoop(Model model, List<Tool> tools, Budget budget) {
        this.model = model;
        // In a fixed order, so that the same question is the same request on every run.
        this.tools = tools.stream().sorted((one, two) -> one.name().compareTo(two.name())).toList();
        this.budget = budget;
    }

    public Run run(int customerId, String question) {
        long started = System.nanoTime();
        var conversation = new ArrayList<JsonNode>();
        conversation.add(ModelWire.userMessage(question));
        int modelCalls = 0;
        int toolCalls = 0;
        int inputTokens = 0;
        int outputTokens = 0;
        int lastInput = 0;
        while (true) {
            Duration left = this.budget.maxDuration().minusNanos(System.nanoTime() - started);
            StopReason spent = null;
            if (modelCalls >= this.budget.maxSteps()) {
                spent = StopReason.STEP_BUDGET;
            }
            // The next call sends everything again, so it will cost at least what the last one did.
            else if (inputTokens + outputTokens + lastInput > this.budget.maxTokens()) {
                spent = StopReason.TOKEN_BUDGET;
            }
            else if (left.isNegative() || left.isZero()) {
                spent = StopReason.TIME_BUDGET;
            }
            if (spent != null) {
                log.warn("LOOP stopped: {} after {} model calls and {} tokens, for customer {}", spent, modelCalls,
                        inputTokens + outputTokens, customerId);
                return new Run(HANDED_OVER, spent, modelCalls, toolCalls, inputTokens, outputTokens, millis(started));
            }
            Reply reply = this.model.call(SYSTEM, conversation, this.tools, left);
            modelCalls++;
            lastInput = reply.usage().inputTokens();
            inputTokens += lastInput;
            outputTokens += reply.usage().outputTokens();
            if (reply.toolCalls().isEmpty()) {
                return new Run(reply.text(), StopReason.ANSWERED, modelCalls, toolCalls, inputTokens, outputTokens,
                        millis(started));
            }
            // The model's own items go back into the conversation unchanged, then one result for each call.
            conversation.addAll(reply.items());
            for (JsonNode call : reply.toolCalls()) {
                toolCalls++;
                conversation.add(ModelWire.toolResult(call.path("call_id").asString(), result(call, customerId)));
            }
        }
    }

    private static long millis(long started) {
        return (System.nanoTime() - started) / 1_000_000;
    }

    private String result(JsonNode call, int customerId) {
        String name = call.path("name").asString();
        Tool tool = this.tools.stream().filter(one -> one.name().equals(name)).findFirst().orElseThrow();
        JsonNode arguments = ModelWire.JSON.readTree(call.path("arguments").asString());
        log.info("LOOP tool {}({}) for customer {}", name, call.path("arguments").asString(), customerId);
        try {
            return tool.call(arguments, customerId);
        }
        catch (ToolRefusal refusal) {
            return refusal.getMessage();
        }
        catch (RuntimeException failed) {
            // A first attempt at handling a failing tool. Lecture 7.3 shows what this sentence does.
            log.warn("LOOP tool {} failed: {}", name, failed.toString());
            return "The tool failed. Please try again.";
        }
    }
}
