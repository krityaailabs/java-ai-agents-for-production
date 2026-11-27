package mobile.nimbus.assistant.loop;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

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

    /** What a run that was cancelled has for an answer. Nobody reads it: that is why the run was cancelled. */
    static final String NOBODY_WAITING = "This question was not answered. Nobody was waiting for the answer any more.";

    /** Why a run ended. Only the first value means that the model answered. */
    public enum StopReason {

        ANSWERED, ANSWERED_WITHOUT_DATA, STEP_BUDGET, TOKEN_BUDGET, TIME_BUDGET, MODEL_FAILED, REPEATED_CALL, UNVERIFIED,
        CANCELLED, BROKEN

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

    /** With false, the tool calls of one reply run one after the other, as they did before section 14. */
    private final boolean parallelTools;

    /** The system text of every model call of this loop. */
    private final String instructions;

    public AgentLoop(Model model, List<Tool> tools, Budget budget) {
        this(model, tools, budget, Set.of());
    }

    public AgentLoop(Model model, List<Tool> tools, Budget budget, Set<String> ourHosts) {
        this(model, tools, budget, ourHosts, true);
    }

    @Autowired
    public AgentLoop(Model model, List<Tool> tools, Budget budget,
            @Value("${nimbus.loop.our-hosts:}") Set<String> ourHosts,
            @Value("${nimbus.loop.parallel-tools:true}") boolean parallelTools) {
        this(model, tools, budget, ourHosts, parallelTools, SYSTEM);
    }

    /**
     * A loop for another job than the self-service questions: the same moves, the same router, the
     * same checks, with instructions, tools and a budget of its own.
     */
    public AgentLoop(Model model, List<Tool> tools, Budget budget, Set<String> ourHosts, boolean parallelTools,
            String instructions) {
        this.instructions = instructions;
        this.ourHosts = ourHosts;
        this.parallelTools = parallelTools;
        this.model = model;
        // In a fixed order, so that the same question is the same request on every run.
        this.tools = tools.stream().sorted((one, two) -> one.name().compareTo(two.name())).toList();
        this.budget = budget;
    }

    public Run run(int customerId, String question) {
        return run(customerId, question, event -> {
        });
    }

    /**
     * @param listener is told what the run is doing, while it is doing it
     */
    public Run run(int customerId, String question, RunListener listener) {
        var state = new RunState(customerId, question, System.nanoTime(), listener);
        while (true) {
            // Whoever started this run stops it by interrupting its thread. It ends before its next move.
            state.cancelled |= Thread.currentThread().isInterrupted();
            Move move = null;
            try {
                move = Router.next(state, this.budget, left(state.started));
                switch (move) {
                    case CallModel call -> state.modelCall(callModel(state.conversation, state.started));
                    case RunTools tools -> runTools(state, tools.calls());
                    case CheckAnswer check -> checkAnswer(state, check.text());
                    case Repair repair -> repair(state, repair.doubts());
                    case Finish finish -> {
                        return state.end(finish.answer(), finish.stop(), finish.withheld());
                    }
                }
            }
            catch (RuntimeException bug) {
                // Every failure we expect is turned into a reply, a sentence or a stop reason where it happens.
                // What arrives here was not expected by anybody. The run still ends as a run.
                log.error("LOOP run for customer {} broke in {}", customerId,
                        move == null ? "the router" : move.getClass().getSimpleName(), bug);
                return state.end(HANDED_OVER, StopReason.BROKEN, null);
            }
        }
    }

    /** One tool call of a reply, and whether it runs: when the model asks for the same thing again, it does not. */
    private record Planned(JsonNode call, String name, String arguments, boolean runs) {
    }

    /** What a branch brings back: what the model is told, and when the branch was done. A branch touches nothing else. */
    private record Done(String result, long atMillis) {
    }

    /**
     * Runs what the model asked for and tells it the results. The calls of one reply do not wait
     * for each other's results, so they run at the same time. The state is written on this thread
     * only: before the branches start, and after the last one is back. A branch reads from it.
     */
    private void runTools(RunState state, List<JsonNode> calls) {
        // The model's own items go back into the conversation unchanged, then one result for each call.
        state.conversation.addAll(state.reply.items());
        // First, in the model's order: which of the calls run at all.
        var planned = new ArrayList<Planned>();
        for (JsonNode call : calls) {
            String name = call.path("name").asString();
            String arguments = call.path("arguments").asString();
            int times = state.asked.merge(name + " " + arguments, 1, Integer::sum);
            if (times > MAX_SAME_CALL) {
                state.toolCall(name, arguments, "(not run: asked for " + times + " times)", false, state.millis());
                state.repeated = true;
                return;
            }
            planned.add(new Planned(call, name, arguments, times == 1));
        }
        planned.stream().filter(Planned::runs).forEach(one -> state.toolStarted(one.name(), one.arguments()));
        // Then the branches. What each brings back is all that this thread learns of it.
        List<Done> done = this.parallelTools ? together(planned, state) : oneAfterTheOther(planned, state);
        // Last, in the model's order again: the results go into the state.
        for (int n = 0; n < planned.size(); n++) {
            Planned one = planned.get(n);
            String result = done.get(n).result();
            state.withoutData |= result.equals(UNAVAILABLE);
            if (one.runs()) {
                state.toolResults.add(result);
            }
            state.toolCall(one.name(), one.arguments(), result, one.runs(), done.get(n).atMillis());
            state.conversation.add(ModelWire.toolResult(one.call().path("call_id").asString(), result));
        }
        // The model has not seen these results yet. It is called next.
        state.reply = null;
    }

    /** One branch: a tool call, or the sentence that says it was not run again. */
    private Done branch(Planned one, RunState state) {
        // The second time, the tool does not run again. The model is told that it already has the result.
        String result = one.runs() ? result(one.call(), state.customerId) : ALREADY_ASKED;
        return new Done(result, state.millis());
    }

    private List<Done> oneAfterTheOther(List<Planned> planned, RunState state) {
        return planned.stream().map(one -> branch(one, state)).toList();
    }

    /**
     * Every call on a virtual thread of its own. A branch may take as long as the run has left and
     * no longer: then it is interrupted, and the model is told that its data could not be fetched.
     * Leaving the try block waits for all of them, so no branch is still running when the run goes on.
     */
    private List<Done> together(List<Planned> planned, RunState state) {
        if (Thread.currentThread().isInterrupted()) {
            // The run was cancelled before its tools began. No branch is started.
            return planned.stream().map(one -> new Done(UNAVAILABLE, state.millis())).toList();
        }
        try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Done>> branches = planned.stream().map(one -> threads.submit(() -> branch(one, state))).toList();
            var done = new ArrayList<Done>();
            for (int n = 0; n < branches.size(); n++) {
                try {
                    // In nanoseconds: a wait that is rounded down to milliseconds ends a moment before the budget does.
                    done.add(branches.get(n).get(Math.max(0, left(state.started).toNanos()), TimeUnit.NANOSECONDS));
                }
                catch (TimeoutException late) {
                    branches.get(n).cancel(true);
                    log.warn("LOOP tool {} was cut off: the run has no time left", planned.get(n).name());
                    done.add(new Done(UNAVAILABLE, state.millis()));
                }
                catch (InterruptedException cancelled) {
                    // The run was cancelled while its tools were running. They are told to stop, and this thread is told again.
                    branches.forEach(branch -> branch.cancel(true));
                    Thread.currentThread().interrupt();
                    return planned.stream().map(one -> new Done(UNAVAILABLE, state.millis())).toList();
                }
                catch (ExecutionException broken) {
                    // A branch turns every failure of a tool into a sentence. If one throws all the same, it is a bug of ours.
                    throw new IllegalStateException("A tool call failed in a way it should not", broken.getCause());
                }
            }
            return done;
        }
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
        Reply reply = this.model.call(this.instructions, conversation, offered, first);
        // The second try gets only the time that is still left, and none if there is none.
        Duration second = left(started);
        if (reply.failed() && mayPass(reply.status()) && second.isPositive()) {
            log.warn("LOOP model call failed ({}: {}), trying once more", reply.status(), reply.error());
            reply = this.model.call(this.instructions, conversation, offered, second);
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
