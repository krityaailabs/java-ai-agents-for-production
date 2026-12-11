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

import io.micrometer.context.ContextExecutorService;
import mobile.nimbus.assistant.assist.ToolRefusal;
import mobile.nimbus.assistant.loop.ModelWire.Reply;
import mobile.nimbus.assistant.loop.Move.CallModel;
import mobile.nimbus.assistant.loop.Move.CheckAnswer;
import mobile.nimbus.assistant.loop.Move.Finish;
import mobile.nimbus.assistant.loop.Move.Pause;
import mobile.nimbus.assistant.loop.Move.Repair;
import mobile.nimbus.assistant.loop.Move.RunTools;
import mobile.nimbus.assistant.meter.ToolCalls;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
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

    /** The sentence about amounts in SYSTEM, and the one for the channels that cannot show the rupee sign. */
    static final String RUPEE_SIGN = "Amounts are in Indian rupees; write them with the rupee sign.";

    static final String AS_RS = "Amounts are in Indian rupees; write them as Rs. and the amount, for example Rs. 1,249.62.";

    /** How often the model may ask for the same tool with the same arguments in one run. */
    static final int MAX_SAME_CALL = 2;

    /** What the model is told when it asks for something it has already been given. */
    static final String ALREADY_ASKED = "You have already asked for exactly this, and the result is further up in this "
            + "conversation. Nothing has changed since. Use that result.";

    /** What the customer is told when the loop stops without an answer from the model. */
    public static final String HANDED_OVER = "I could not finish answering this, so I have passed your question on to an "
            + "adviser. You do not need to ask again.";

    /** What the customer is told when a promise in the answer could not be kept by our code. It promises nothing. */
    public static final String NOT_PASSED_ON = "I could not finish answering this, and I could not pass it on to an adviser "
            + "either. Nothing was changed. Please contact an adviser.";

    /** What the model is told when its answer is held back. The doubts follow, one sentence each. */
    static final String WRITE_AGAIN = "Your answer was not sent to the customer, for this reason: %s "
            + "Write the answer again. Every amount in it must be an amount that a tool returned, written as the tool "
            + "returned it. Do not add, subtract or work out amounts.";

    /** What the customer is told when a kill switch stopped the run. Nothing was passed on: it says so. */
    static final String SWITCHED_OFF = "Our assistant is switched off at the moment, so this was not finished, and nothing was "
            + "changed. Please try again later.";

    /** What a run that was cancelled has for an answer. Nobody reads it: that is why the run was cancelled. */
    static final String NOBODY_WAITING = "This question was not answered. Nobody was waiting for the answer any more.";

    /**
     * Why a run ended. Only the first value means that the model answered. The last value is the
     * exception: a run that is WAITING has not ended. It goes on when a person has decided.
     */
    public enum StopReason {

        ANSWERED, ANSWERED_WITHOUT_DATA, STEP_BUDGET, TOKEN_BUDGET, TIME_BUDGET, MODEL_FAILED, REPEATED_CALL, UNVERIFIED,
        CANCELLED, BROKEN, WAITING, SWITCHED_OFF

    }

    /** What the model is told when it makes a second proposal in a request that has already had one. */
    static final String ONE_PROPOSAL = "One proposal can go to a person in one request, and this request has had "
            + "one. Nothing was done with this one. Tell the customer to ask again for anything else.";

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

    /** Where a run of this loop waits. Null for a loop that has no tool that needs approval. */
    private final Parking parking;

    /** The company's rules that this loop checks in code. */
    private final Rules rules;

    public AgentLoop(Model model, List<Tool> tools, Budget budget) {
        this(model, tools, budget, Set.of());
    }

    public AgentLoop(Model model, List<Tool> tools, Budget budget, Set<String> ourHosts) {
        this(model, tools, budget, ourHosts, true);
    }

    public AgentLoop(Model model, List<Tool> tools, Budget budget, Set<String> ourHosts, boolean parallelTools) {
        this(model, tools, budget, ourHosts, parallelTools, SYSTEM, null);
    }

    /** The self-service assistant, with the company's rules for its answers. */
    public AgentLoop(Model model, List<Tool> tools, Budget budget, Set<String> ourHosts, boolean parallelTools, Rules rules) {
        this(model, tools, budget, ourHosts, parallelTools, false, rules);
    }

    /**
     * @param amountsAsRs write amounts as Rs. and the amount: the text messages that carry our answers cannot
     *        show the rupee sign, and the app should say the same as the message
     */
    @Autowired
    public AgentLoop(Model model, List<Tool> tools, Budget budget,
            @Value("${nimbus.loop.our-hosts:}") Set<String> ourHosts,
            @Value("${nimbus.loop.parallel-tools:true}") boolean parallelTools,
            @Value("${nimbus.loop.amounts-as-rs:false}") boolean amountsAsRs,
            @Qualifier("selfServiceRules") Rules rules) {
        this(model, tools, budget, ourHosts, parallelTools, amountsAsRs ? SYSTEM.replace(RUPEE_SIGN, AS_RS) : SYSTEM, null, rules);
    }

    /**
     * A loop for another job than the self-service questions: the same moves, the same router, the
     * same checks, with instructions, tools and a budget of its own.
     */
    public AgentLoop(Model model, List<Tool> tools, Budget budget, Set<String> ourHosts, boolean parallelTools,
            String instructions, Parking parking) {
        this(model, tools, budget, ourHosts, parallelTools, instructions, parking, Rules.NONE);
    }

    /**
     * @param rules what this loop checks in code besides its budgets: before a tool call runs
     */
    public AgentLoop(Model model, List<Tool> tools, Budget budget, Set<String> ourHosts, boolean parallelTools,
            String instructions, Parking parking, Rules rules) {
        this.rules = rules;
        if (parking == null && tools.stream().anyMatch(Tool::needsApproval)) {
            throw new IllegalArgumentException("A loop with a tool that needs approval needs a place where its runs wait");
        }
        this.parking = parking;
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
        return work(new RunState(customerId, question, System.nanoTime(), listener));
    }

    /**
     * @param runId the name under which this run can be found again if it has to wait
     */
    public Run run(String runId, int customerId, String question, RunListener listener) {
        return work(new RunState(runId, customerId, question, System.nanoTime(), listener));
    }

    /**
     * Section 17. A run that is written down before every model call, so that another process can finish it.
     *
     * @param checkpoints where it is written down
     */
    public Run run(String runId, int customerId, String question, RunListener listener, Checkpoints checkpoints) {
        return run(runId, customerId, question, List.of(), listener, checkpoints);
    }

    /**
     * Section 21. A run that begins with something our own checks found in the question.
     *
     * @param flags what was found. It is in the run from its first write, and goes with a proposal to the person who decides.
     */
    public Run run(String runId, int customerId, String question, List<String> flags, RunListener listener, Checkpoints checkpoints) {
        RunState state = new RunState(runId, customerId, question, System.nanoTime(), listener);
        state.flags.addAll(flags);
        state.checkpoints = checkpoints;
        return work(state);
    }

    /**
     * Section 17. Goes on with a run that was written down while it worked, in a process that then died. Whatever it did
     * after it was written down is done again: the model call, and the tools that call asked for.
     */
    public Run goOn(String run, RunListener listener, Checkpoints checkpoints) {
        RunState state = RunState.loaded(run, System.nanoTime(), listener);
        state.checkpoints = checkpoints;
        return work(state);
    }

    /**
     * Goes on with a run that has waited for a person.
     *
     * @param run the run as text, as it was handed over when it stopped
     * @param decision what the model is told about the decision, in place of a result of the call that proposed
     * @param listener whoever watches from now on
     */
    public Run resume(String run, String decision, RunListener listener) {
        RunState state = RunState.loaded(run, System.nanoTime(), listener);
        state.decided(decision);
        return work(state);
    }

    /** Makes moves until the run ends or has to wait. */
    private Run work(RunState state) {
        int customerId = state.customerId;
        while (true) {
            // Whoever started this run stops it by interrupting its thread. It ends before its next move.
            state.cancelled |= Thread.currentThread().isInterrupted();
            Move move = null;
            try {
                move = Router.next(state, this.budget, left(state.started));
                if (move instanceof CallModel) {
                    // Section 17: before every model call, the run as it is. A run that cannot be written down stops here.
                    state.checkpoints.save(state.id, state.customerId, state.checkpoint());
                }
                switch (move) {
                    case CallModel call -> state.modelCall(callModel(state.conversation, state.started));
                    case RunTools tools -> runTools(state, tools.calls());
                    case CheckAnswer check -> checkAnswer(state, check.text());
                    case Repair repair -> repair(state, repair.doubts());
                    case Pause pause -> {
                        // Whoever keeps the run says what the customer is told meanwhile.
                        String meanwhile = this.parking.park(new Parked(state.id, state.customerId, state.question, pause.proposal(), state.saved(),
                                List.copyOf(state.flags)));
                        return state.pause(meanwhile);
                    }
                    case Finish finish -> {
                        return leave(state, finish.answer(), finish.stop(), finish.withheld());
                    }
                }
            }
            catch (Checkpoints.Lost lost) {
                // Section 17: another execution has this run now. This one ends without an answer of its own.
                throw lost;
            }
            catch (RuntimeException bug) {
                // Every failure we expect is turned into a reply, a sentence or a stop reason where it happens.
                // What arrives here was not expected by anybody. The run still ends as a run.
                log.error("LOOP run for customer {} broke in {}", customerId,
                        move == null ? "the router" : move.getClass().getSimpleName(), bug);
                return leave(state, HANDED_OVER, StopReason.BROKEN, null);
            }
        }
    }

    /**
     * One tool call of a reply, and whether it runs.
     *
     * @param instead null when the call runs; otherwise the sentence that the model is told in place of a result
     */
    private record Planned(JsonNode call, String name, String arguments, String instead) {

        boolean runs() {
            return this.instead == null;
        }

    }

    /**
     * Section 21: the end of every run. The rules see the answer once more before it leaves: an answer that says the
     * question was passed on to an adviser is true only if something was passed on, and that is code, not words.
     */
    private Run leave(RunState state, String answer, StopReason stop, String withheld) {
        String leaving;
        try {
            leaving = this.rules.leaving(new Rules.Leaving(state.id, state.customerId, state.question, answer, stop));
        }
        catch (RuntimeException failed) {
            log.error("LOOP the answer for customer {} could not be seen off", state.customerId, failed);
            leaving = NOT_PASSED_ON;
        }
        return state.end(leaving, stop, withheld);
    }

    /**
     * What a branch brings back: what the model is told, and when the branch was done. A branch touches nothing else.
     *
     * @param fromTheTool true when the text is what the tool returned; false for a refusal, a failure or a call that did not run
     * @param found what a rule of ours found in the call, for the person who decides; null for nothing
     */
    private record Done(String result, long atMillis, boolean fromTheTool, String found) {

        Done(String result, long atMillis, boolean fromTheTool) {
            this(result, atMillis, fromTheTool, null);
        }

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
            String instead = times > 1 ? ALREADY_ASKED : null;
            if (instead == null && needsApproval(name) && state.proposals > 0) {
                instead = ONE_PROPOSAL;
            }
            planned.add(new Planned(call, name, arguments, instead));
        }
        planned.stream().filter(Planned::runs).forEach(one -> state.toolStarted(one.name(), one.arguments()));
        // Then the branches. What each brings back is all that this thread learns of it.
        List<Done> done = this.parallelTools ? together(planned, state) : oneAfterTheOther(planned, state);
        // Last, in the model's order again: the results go into the state.
        for (int n = 0; n < planned.size(); n++) {
            Planned one = planned.get(n);
            String result = done.get(n).result();
            if (done.get(n).found() != null) {
                // A rule of ours sent this call back. That stays in the run, whatever the model does next.
                state.flag(done.get(n).found());
            }
            if (done.get(n).fromTheTool() && needsApproval(one.name())) {
                if (state.waiting == null) {
                    // The tool checked the proposal and did not refuse. What it returned is for a person to read.
                    // The model gets no result for this call now. The decision will be its result.
                    state.propose(new Proposal(one.call().path("call_id").asString(), one.name(), one.arguments(), result),
                            done.get(n).atMillis());
                    continue;
                }
                result = ONE_PROPOSAL;
            }
            else if (!one.runs() && state.waiting != null && needsApproval(one.name())) {
                // The same proposal twice in one reply. "You already have the result" would not be true: there is none yet.
                result = ONE_PROPOSAL;
            }
            state.withoutData |= result.equals(UNAVAILABLE);
            if (one.runs()) {
                state.toolResults.add(result);
            }
            state.toolCall(one.name(), one.arguments(), result, one.runs(), done.get(n).atMillis());
            state.conversation.add(ModelWire.toolResult(one.call().path("call_id").asString(), result));
        }
        // The model has not seen these results yet. It is called next, unless the run now waits for a person.
        state.reply = null;
    }

    private boolean needsApproval(String name) {
        return this.tools.stream().anyMatch(tool -> tool.name().equals(name) && tool.needsApproval());
    }

    /** One branch: a tool call, or the sentence that says it was not run again. */
    private Done branch(Planned one, RunState state) {
        if (!one.runs()) {
            // The tool does not run. The model is told why: it already has the result, or it has had its one proposal.
            return new Done(one.instead(), state.millis(), false);
        }
        Told told = ToolCalls.observed(one.name(), this.tools.stream().map(Tool::name).toList(),
                () -> result(one.call(), state.customerId));
        return new Done(told.text(), state.millis(), told.fromTheTool(), told.found());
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
            return planned.stream().map(one -> new Done(UNAVAILABLE, state.millis(), false)).toList();
        }
        // Each branch's thread carries the run's observation, so that its tool call shows under the run in a trace.
        try (ExecutorService threads = ContextExecutorService.wrap(Executors.newVirtualThreadPerTaskExecutor())) {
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
                    done.add(new Done(UNAVAILABLE, state.millis(), false));
                }
                catch (InterruptedException cancelled) {
                    // The run was cancelled while its tools were running. They are told to stop, and this thread is told again.
                    branches.forEach(branch -> branch.cancel(true));
                    Thread.currentThread().interrupt();
                    return planned.stream().map(one -> new Done(UNAVAILABLE, state.millis(), false)).toList();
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
        var doubts = new ArrayList<String>();
        boolean repairable = true;
        if (this.budget.checkAnswers()) {
            // Two kinds of doubt: amounts that no tool returned, and addresses that are not ours.
            List<String> strangers = AnswerCheck.strangers(text, this.ourHosts);
            doubts.addAll(AnswerCheck.doubts(text, state.toolResults));
            doubts.addAll(strangers);
            repairable = strangers.isEmpty();
        }
        // And the company's rules for what an answer may say, whether or not the amount check is on: switching off a
        // noisy check must not switch off these. Breaking one may be repaired, like a wrong amount.
        doubts.addAll(this.rules.doubts(text, state.toolResults));
        state.doubts = List.copyOf(doubts);
        state.repairable = repairable;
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
    private Told result(JsonNode call, int customerId) {
        String name = call.path("name").asString();
        Tool tool = this.tools.stream().filter(one -> one.name().equals(name)).findFirst().orElse(null);
        if (tool == null) {
            return Told.byUs("There is no tool called " + name + ". The tools are: "
                    + String.join(", ", this.tools.stream().map(Tool::name).toList()) + ".");
        }
        JsonNode arguments;
        try {
            arguments = ModelWire.JSON.readTree(call.path("arguments").asString());
        }
        catch (RuntimeException unreadable) {
            return Told.byUs("The arguments were not valid JSON. Send them again as one JSON object.");
        }
        // A rule of ours that says no is the same, for the model, as a tool that refuses: a sentence to read.
        var broken = this.rules.beforeCall(name, arguments, customerId);
        if (broken.isPresent()) {
            return new Told(broken.get().told(), false, broken.get().found());
        }
        log.info("LOOP tool {}({}) for customer {}", name, call.path("arguments").asString(), customerId);
        try {
            return new Told(tool.call(arguments, customerId), true);
        }
        catch (ToolRefusal refusal) {
            // Written by the tool for the model to read.
            return Told.byUs(refusal.getMessage());
        }
        catch (RuntimeException failed) {
            // Written by nobody for the model. It goes to our log and not to the provider.
            log.error("LOOP tool {} failed: {}", name, failed.toString(), failed);
            return Told.byUs(UNAVAILABLE);
        }
    }

    /**
     * What the model is told about one tool call.
     *
     * @param fromTheTool true when the text is the tool's result; false when the tool refused, failed or was never reached
     * @param found what a rule of ours found in the call, for the person who decides; null for nothing
     */
    private record Told(String text, boolean fromTheTool, String found) {

        Told(String text, boolean fromTheTool) {
            this(text, fromTheTool, null);
        }

        static Told byUs(String sentence) {
            return new Told(sentence, false);
        }

    }
}
