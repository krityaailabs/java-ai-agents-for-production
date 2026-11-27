package mobile.nimbus.assistant.loop;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import mobile.nimbus.assistant.assist.ToolRefusal;
import mobile.nimbus.assistant.loop.ModelWire.Reply;
import mobile.nimbus.assistant.loop.Move.CallModel;
import mobile.nimbus.assistant.loop.Move.CheckAnswer;
import mobile.nimbus.assistant.loop.Move.Finish;
import mobile.nimbus.assistant.loop.Move.Repair;
import mobile.nimbus.assistant.loop.Move.RunTools;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * The agent loop, written by hand: call the model; if it asks for tools, run them and tell
 * it the results; call it again; stop when it answers in words, or when a budget is used up.
 * What a run knows is in {@link RunState}. Which move comes next is decided in {@link Router}.
 * This class makes the moves.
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

    /** What the model is told when its answer is held back. The doubts follow, one sentence each. */
    static final String WRITE_AGAIN = "Your answer was not sent to the customer, for this reason: %s "
            + "Write the answer again. Every amount in it must be an amount that a tool returned, written as the tool "
            + "returned it. Do not add, subtract or work out amounts.";

    /** Why a run ended. Only the first value means that the model answered. */
    public enum StopReason {

        ANSWERED, ANSWERED_WITHOUT_DATA, STEP_BUDGET, TOKEN_BUDGET, TIME_BUDGET, MODEL_FAILED, REPEATED_CALL, UNVERIFIED

    }

    /**
     * One thing that happened in a run: a model call or a tool call.
     *
     * @param atMillis when it finished, counted from the start of the run
     * @param what for a model call, what the model did; for a tool call, the tool and its arguments
     * @param outcome for a tool call, the beginning of what the model was told
     */
    public record Step(long atMillis, String kind, String what, int inputTokens, int outputTokens, String outcome) {
    }

    /**
     * What one question came to.
     *
     * @param stop why the loop ended
     * @param withheld what the model wrote, when it was not shown to the customer; otherwise null
     * @param steps everything that happened, in order
     */
    public record Run(String answer, StopReason stop, int modelCalls, int toolCalls, int inputTokens, int outputTokens,
            long millis, String withheld, List<Step> steps) {
    }

    private final Model model;

    private final List<Tool> tools;

    private final Budget budget;

    /** The hosts that an answer may send a customer to. With none named, an answer may hold no web address. */
    private final Set<String> ourHosts;

    public AgentLoop(Model model, List<Tool> tools, Budget budget) {
        this(model, tools, budget, Set.of());
    }

    @Autowired
    public AgentLoop(Model model, List<Tool> tools, Budget budget,
            @Value("${nimbus.loop.our-hosts:}") Set<String> ourHosts) {
        this.ourHosts = ourHosts;
        this.model = model;
        // In a fixed order, so that the same question is the same request on every run.
        this.tools = tools.stream().sorted((one, two) -> one.name().compareTo(two.name())).toList();
        this.budget = budget;
    }

    public Run run(int customerId, String question) {
        var state = new RunState(customerId, question, System.nanoTime());
        while (true) {
            switch (Router.next(state, this.budget, left(state.started))) {
                case CallModel call -> state.modelCall(callModel(state.conversation, state.started));
                case RunTools tools -> runTools(state, tools.calls());
                case CheckAnswer check -> checkAnswer(state, check.text());
                case Repair repair -> repair(state, repair.doubts());
                case Finish finish -> {
                    return state.end(finish.answer(), finish.stop(), finish.withheld());
                }
            }
        }
    }

    /** Runs what the model asked for, one call after the other, and tells it the results. */
    private void runTools(RunState state, List<JsonNode> calls) {
        // The model's own items go back into the conversation unchanged, then one result for each call.
        state.conversation.addAll(state.reply.items());
        for (JsonNode call : calls) {
            String name = call.path("name").asString();
            String arguments = call.path("arguments").asString();
            int times = state.asked.merge(name + " " + arguments, 1, Integer::sum);
            if (times > MAX_SAME_CALL) {
                state.toolCall(name, arguments, "(not run: asked for " + times + " times)", false);
                state.repeated = true;
                return;
            }
            // The second time, the tool does not run again. The model is told that it already has the result.
            String result = times == 1 ? result(call, state.customerId) : ALREADY_ASKED;
            state.withoutData |= result.equals(UNAVAILABLE);
            if (times == 1) {
                state.toolResults.add(result);
            }
            state.toolCall(name, arguments, result, times == 1);
            state.conversation.add(ModelWire.toolResult(call.path("call_id").asString(), result));
        }
        // The model has not seen these results yet. It is called next.
        state.reply = null;
    }

    /** Writes into the state what this service will not vouch for in the model's answer. */
    private void checkAnswer(RunState state, String text) {
        if (!this.budget.checkAnswers()) {
            state.doubts = List.of();
            return;
        }
        // Two kinds of doubt: amounts that no tool returned, and addresses that are not ours.
        List<String> strangers = AnswerCheck.strangers(text, this.ourHosts);
        var doubts = new ArrayList<String>(AnswerCheck.doubts(text, state.toolResults));
        doubts.addAll(strangers);
        state.doubts = List.copyOf(doubts);
        state.repairable = strangers.isEmpty();
        if (!state.doubts.isEmpty()) {
            log.warn("LOOP answer withheld for customer {}: {}", state.customerId, state.doubts);
            state.heldBack(state.doubts);
        }
    }

    /**
     * Sends a held-back answer back to the model with the reason. The answer stays in the
     * conversation, so the model reads what it wrote and what was wrong with it. Whatever it
     * writes next is checked like any other answer.
     */
    private void repair(RunState state, List<String> doubts) {
        state.conversation.addAll(state.reply.items());
        state.conversation.add(ModelWire.developerMessage(WRITE_AGAIN.formatted(String.join(" ", doubts))));
        state.repairs++;
        state.doubts = null;
        state.reply = null;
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
        // A tool that cannot be described cannot be offered. The model is told about the others.
        List<Tool> offered = this.tools.stream().filter(Tool::available).toList();
        Reply reply = this.model.call(SYSTEM, conversation, offered, first);
        // The second try gets only the time that is still left, and none if there is none.
        Duration second = left(started);
        if (reply.failed() && mayPass(reply.status()) && second.isPositive()) {
            log.warn("LOOP model call failed ({}: {}), trying once more", reply.status(), reply.error());
            reply = this.model.call(SYSTEM, conversation, offered, second);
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
