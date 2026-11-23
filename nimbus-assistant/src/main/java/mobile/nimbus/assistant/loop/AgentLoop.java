package mobile.nimbus.assistant.loop;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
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

    /** How often the model may ask for the same tool with the same arguments in one run. */
    static final int MAX_SAME_CALL = 2;

    /** What the model is told when it asks for something it has already been given. */
    static final String ALREADY_ASKED = "You have already asked for exactly this, and the result is further up in this "
            + "conversation. Nothing has changed since. Use that result.";

    /** What the customer is told when the loop stops without an answer from the model. */
    static final String HANDED_OVER = "I could not finish answering this, so I have passed your question on to an "
            + "adviser. You do not need to ask again.";

    /** Why a run ended. Only the first value means that the model answered. */
    public enum StopReason {

        ANSWERED, ANSWERED_WITHOUT_DATA, STEP_BUDGET, TOKEN_BUDGET, TIME_BUDGET, MODEL_FAILED, REPEATED_CALL, UNVERIFIED

    }

    /**
     * What one question came to.
     *
     * @param stop why the loop ended
     * @param withheld what the model wrote, when it was not shown to the customer; otherwise null
     */
    public record Run(String answer, StopReason stop, int modelCalls, int toolCalls, int inputTokens, int outputTokens,
            long millis, String withheld) {

        Run(String answer, StopReason stop, int modelCalls, int toolCalls, int inputTokens, int outputTokens,
                long millis) {
            this(answer, stop, modelCalls, toolCalls, inputTokens, outputTokens, millis, null);
        }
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
        // True once a tool could not fetch what it was asked for. The answer is then an apology, not an answer.
        boolean withoutData = false;
        // Every tool call of this run, as name and arguments, with how often the model has asked for it.
        var asked = new HashMap<String, Integer>();
        // What the tools returned in this run. The final answer is checked against it.
        var toolResults = new ArrayList<String>();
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
            Reply reply = callModel(conversation, started);
            modelCalls++;
            lastInput = reply.usage().inputTokens();
            inputTokens += lastInput;
            outputTokens += reply.usage().outputTokens();
            if (reply.failed()) {
                // A call that our own time limit cut off is the time budget speaking, not the provider.
                StopReason why = left(started).isPositive() ? StopReason.MODEL_FAILED : StopReason.TIME_BUDGET;
                log.error("LOOP stopped: {} ({}: {}), for customer {}", why, reply.status(), reply.error(), customerId);
                return new Run(HANDED_OVER, why, modelCalls, toolCalls, inputTokens, outputTokens, millis(started));
            }
            if (reply.toolCalls().isEmpty()) {
                if (reply.text().isBlank()) {
                    // No tool call and no words: that is not an answer, whatever the status says.
                    return new Run(HANDED_OVER, StopReason.MODEL_FAILED, modelCalls, toolCalls, inputTokens, outputTokens,
                            millis(started));
                }
                List<String> doubts = this.budget.checkAnswers() ? AnswerCheck.doubts(reply.text(), toolResults)
                        : List.of();
                if (!doubts.isEmpty()) {
                    // Nobody reads this answer before the customer does. So it is not sent.
                    log.warn("LOOP answer withheld for customer {}: {}", customerId, doubts);
                    return new Run(HANDED_OVER, StopReason.UNVERIFIED, modelCalls, toolCalls, inputTokens, outputTokens,
                            millis(started), reply.text());
                }
                return new Run(reply.text(), withoutData ? StopReason.ANSWERED_WITHOUT_DATA : StopReason.ANSWERED,
                        modelCalls, toolCalls, inputTokens, outputTokens, millis(started));
            }
            // The model's own items go back into the conversation unchanged, then one result for each call.
            conversation.addAll(reply.items());
            for (JsonNode call : reply.toolCalls()) {
                int times = asked.merge(call.path("name").asString() + " " + call.path("arguments").asString(), 1,
                        Integer::sum);
                if (times > MAX_SAME_CALL) {
                    log.warn("LOOP stopped: {} asked for {} times, for customer {}", call.path("name").asString(), times,
                            customerId);
                    return new Run(HANDED_OVER, StopReason.REPEATED_CALL, modelCalls, toolCalls, inputTokens, outputTokens,
                            millis(started));
                }
                // The second time, the tool does not run again. The model is told that it already has the result.
                String result = times == 1 ? result(call, customerId) : ALREADY_ASKED;
                withoutData |= result.equals(UNAVAILABLE);
                if (times == 1) {
                    toolResults.add(result);
                }
                toolCalls += times == 1 ? 1 : 0;
                conversation.add(ModelWire.toolResult(call.path("call_id").asString(), result));
            }
        }
    }

    private static long millis(long started) {
        return (System.nanoTime() - started) / 1_000_000;
    }

    /**
     * One model call, tried a second time if the first failed in a way that may pass: no answer
     * at all, too many requests, or a fault on the provider's side. A request the provider
     * rejects is not sent again. It would be rejected again.
     */
    private Reply callModel(List<JsonNode> conversation, long started) {
        Duration first = left(started);
        if (!first.isPositive()) {
            return new Reply(0, List.of(), new ModelWire.Usage(0, 0), "no time left for a model call");
        }
        Reply reply = this.model.call(SYSTEM, conversation, this.tools, first);
        // The second try gets only the time that is still left, and none if there is none.
        Duration second = left(started);
        if (reply.failed() && mayPass(reply.status()) && second.isPositive()) {
            log.warn("LOOP model call failed ({}: {}), trying once more", reply.status(), reply.error());
            reply = this.model.call(SYSTEM, conversation, this.tools, second);
        }
        return reply;
    }

    private Duration left(long started) {
        return this.budget.maxDuration().minusNanos(System.nanoTime() - started);
    }

    private static boolean mayPass(int status) {
        return status == 0 || status == 429 || status >= 500;
    }

    /** What the model is told when a tool breaks. Nothing of the failure itself is in it. */
    static final String UNAVAILABLE = "This information cannot be fetched at the moment. Do not guess it. "
            + "Tell the customer that an adviser will get back to them.";

    /**
     * Runs one tool call and returns what the model is told. Whatever goes wrong here, the
     * model gets a sentence, and the loop goes on: a bad call is information for the model,
     * not a reason for our service to fail.
     */
    private String result(JsonNode call, int customerId) {
        String name = call.path("name").asString();
        Tool tool = this.tools.stream().filter(one -> one.name().equals(name)).findFirst().orElse(null);
        if (tool == null) {
            return "There is no tool called " + name + ". The tools are: "
                    + String.join(", ", this.tools.stream().map(Tool::name).toList()) + ".";
        }
        JsonNode arguments;
        try {
            arguments = ModelWire.JSON.readTree(call.path("arguments").asString());
        }
        catch (RuntimeException unreadable) {
            return "The arguments were not valid JSON. Send them again as one JSON object.";
        }
        log.info("LOOP tool {}({}) for customer {}", name, call.path("arguments").asString(), customerId);
        try {
            return tool.call(arguments, customerId);
        }
        catch (ToolRefusal refusal) {
            // Written by the tool for the model to read.
            return refusal.getMessage();
        }
        catch (RuntimeException failed) {
            // Written by nobody for the model. It goes to our log and not to the provider.
            log.error("LOOP tool {} failed: {}", name, failed.toString(), failed);
            return UNAVAILABLE;
        }
    }
}
