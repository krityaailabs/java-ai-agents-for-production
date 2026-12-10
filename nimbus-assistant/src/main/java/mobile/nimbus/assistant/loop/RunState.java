package mobile.nimbus.assistant.loop;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import mobile.nimbus.assistant.loop.AgentLoop.Run;
import mobile.nimbus.assistant.loop.AgentLoop.Step;
import mobile.nimbus.assistant.loop.AgentLoop.StopReason;
import mobile.nimbus.assistant.loop.ModelWire.Reply;
import mobile.nimbus.assistant.meter.Tasks;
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

    /** The name of this run. A run that waits is found again by it. */
    final String id;

    final int customerId;

    /** What the customer wrote, as it came in. */
    final String question;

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

    /** True once the thread of this run was interrupted: whoever asked is not waiting any more. */
    boolean cancelled;

    /** True once the model has asked for the same thing more often than it may. */
    boolean repeated;

    /** The proposal that this run is waiting for a decision on. Null while it is not waiting. */
    Proposal waiting;

    /** How many proposals of this run have gone to a person. */
    int proposals;

    /** How long the run had worked when it was written down, in nanoseconds; -1 while it has not been. */
    private long workedWhenWritten = -1;

    /** The input tokens of the last model call. The next call sends everything again, so it costs at least as much. */
    int lastInput;

    int modelCalls;

    int toolCalls;

    int inputTokens;

    int outputTokens;

    private final List<Step> steps = new ArrayList<>();

    /**
     * The version of the written form below. It goes up whenever a field is added, renamed or given a new
     * meaning. A run that was written by other code than this is not loaded by guessing.
     * Format 2 (section 21) adds what our own checks found in the run. Format 1 is still read, as a run in which
     * nothing was found. Code that knows only format 1 refuses a run of format 2: it would take the run over and
     * lose what the adviser has to be told.
     */
    static final int FORMAT = 2;

    /** The oldest format that this code still reads. */
    static final int OLDEST_READ = 1;

    /**
     * A run as it is written down while it waits. Three things of a run are not in it. The reply
     * and the doubts are empty whenever a run waits. And nobody is watching a run that waits, so
     * there is no listener: whoever goes on with the run brings a new one.
     *
     * @param workedNanos how long the run has worked so far. Not when it began: the clock that
     *        measured that belongs to one process, and means nothing in the next.
     * @param flags what our own checks found in the run (section 21). A run written before that section has none.
     */
    record Saved(int format, String id, int customerId, String question, long workedNanos, List<JsonNode> conversation,
            Map<String, Integer> asked, List<String> toolResults, boolean withoutData, boolean repairable, int repairs,
            boolean repeated, int lastInput, int modelCalls, int toolCalls, int inputTokens, int outputTokens,
            int proposals, Proposal waiting, List<Step> steps, List<String> flags) {
    }

    /** A run was written down in a form that this code does not read. */
    public static class UnknownFormat extends IllegalStateException {

        UnknownFormat(String message) {
            super(message);
        }

    }

    /** Whoever is watching. Replaced by nobody as soon as it throws. */
    private RunListener listener;

    /** Section 17: where this run is written down before every model call. Not a part of the run itself. */
    Checkpoints checkpoints = Checkpoints.NONE;

    /**
     * Section 21: what our own checks found in this run, for the person who decides on it. It is a part of the run:
     * written down with it before every model call, so whoever goes on with the run, in any process, has it too.
     */
    final List<String> flags = new ArrayList<>();

    /** Keeps what was found, once: a model that is sent back three times for the same thing leaves one line, not three. */
    void flag(String found) {
        if (!this.flags.contains(found)) {
            this.flags.add(found);
        }
    }

    RunState(int customerId, String question, long started) {
        this(customerId, question, started, event -> {
        });
    }

    RunState(int customerId, String question, long started, RunListener listener) {
        this(UUID.randomUUID().toString(), customerId, question, started, listener);
    }

    RunState(String id, int customerId, String question, long started, RunListener listener) {
        this.id = id;
        this.question = question;
        this.customerId = customerId;
        this.started = started;
        this.listener = listener;
        this.conversation.add(ModelWire.userMessage(question));
        tell(new RunEvent.Started(millis(), customerId));
    }

    /** A run that was written down, loaded again. The clock starts where it stopped. */
    private RunState(Saved saved, long now, RunListener listener) {
        this.id = saved.id();
        this.customerId = saved.customerId();
        this.question = saved.question();
        this.started = now - saved.workedNanos();
        this.listener = listener;
        this.conversation.addAll(saved.conversation());
        this.asked.putAll(saved.asked());
        this.toolResults.addAll(saved.toolResults());
        this.withoutData = saved.withoutData();
        this.repairable = saved.repairable();
        this.repairs = saved.repairs();
        this.repeated = saved.repeated();
        this.lastInput = saved.lastInput();
        this.modelCalls = saved.modelCalls();
        this.toolCalls = saved.toolCalls();
        this.inputTokens = saved.inputTokens();
        this.outputTokens = saved.outputTokens();
        this.proposals = saved.proposals();
        this.waiting = saved.waiting();
        this.steps.addAll(saved.steps());
        if (saved.flags() != null) {
            this.flags.addAll(saved.flags());
        }
    }

    /** The run as text. Only a run that waits for a person is written down: that is the one moment at which nothing is half done. */
    String saved() {
        if (this.waiting == null || this.reply != null || this.doubts != null) {
            throw new IllegalStateException("Only a run that waits for a person can be written down");
        }
        // From here on the run does no work until somebody goes on with it. What it reports as its time is this moment.
        this.workedWhenWritten = System.nanoTime() - this.started;
        return ModelWire.JSON.writeValueAsString(new Saved(FORMAT, this.id, this.customerId, this.question,
                this.workedWhenWritten, this.conversation, this.asked, this.toolResults, this.withoutData,
                this.repairable, this.repairs, this.repeated, this.lastInput, this.modelCalls, this.toolCalls,
                this.inputTokens, this.outputTokens, this.proposals, this.waiting, this.steps, List.copyOf(this.flags)));
    }

    /**
     * Section 17. The run as text while it works, at a moment when nothing is half done: no reply waits to be acted on,
     * and no answer to be checked. The same format as a run that waits, with no proposal in it.
     */
    String checkpoint() {
        if (this.reply != null || this.doubts != null || this.waiting != null) {
            throw new IllegalStateException("A run is written down only between two steps");
        }
        return ModelWire.JSON.writeValueAsString(new Saved(FORMAT, this.id, this.customerId, this.question,
                System.nanoTime() - this.started, this.conversation, this.asked, this.toolResults, this.withoutData,
                this.repairable, this.repairs, this.repeated, this.lastInput, this.modelCalls, this.toolCalls,
                this.inputTokens, this.outputTokens, this.proposals, null, this.steps, List.copyOf(this.flags)));
    }

    /**
     * @param now the JDK's nanosecond clock at this moment, in this process
     * @param listener whoever is watching from now on
     */
    static RunState loaded(String saved, long now, RunListener listener) {
        JsonNode read = ModelWire.JSON.readTree(saved);
        int format = read.path("format").asInt(-1);
        if (format < OLDEST_READ || format > FORMAT) {
            throw new UnknownFormat("This run was written in format " + read.path("format") + ", and this code reads formats "
                    + OLDEST_READ + " to " + FORMAT);
        }
        return new RunState(ModelWire.JSON.treeToValue(read, Saved.class), now, listener);
    }

    /**
     * Everything that happens in a run goes through here, once: into the trace, for whoever reads
     * the record afterwards, and to the listener, for whoever is watching now.
     */
    private void tell(RunEvent event) {
        switch (event) {
            case RunEvent.ModelCalled model ->
                this.steps.add(new Step(model.atMillis(), "model", model.what(), model.inputTokens(), model.outputTokens(), null));
            case RunEvent.ToolFinished tool ->
                this.steps.add(new Step(tool.atMillis(), "tool", tool.name() + tool.arguments(), 0, 0, tool.outcome()));
            case RunEvent.AnswerHeldBack check ->
                this.steps.add(new Step(check.atMillis(), "check", "answer held back", 0, 0, shortened(String.join(" ", check.doubts()))));
            case RunEvent.Paused paused ->
                this.steps.add(new Step(paused.atMillis(), "pause", "waiting for a person: " + paused.tool() + paused.arguments(), 0, 0, null));
            // The start of a run, the start of a tool call and the end of a run are not steps of the trace.
            case RunEvent.Started started -> {
            }
            case RunEvent.ToolStarted started -> {
            }
            case RunEvent.Stopped stopped -> {
            }
        }
        try {
            this.listener.on(event);
        }
        catch (RuntimeException deaf) {
            // Watching a run is not a part of the run. A listener that fails is not told anything more.
            log.warn("LOOP a listener failed at {} and is not told anything more: {}", event.getClass().getSimpleName(),
                    deaf.toString());
            this.listener = ignored -> {
            };
        }
    }

    private static String shortened(String text) {
        return text.length() <= 60 ? text : text.substring(0, 57) + "...";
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
        tell(new RunEvent.ModelCalled(millis(), what, reply.usage().inputTokens(), reply.usage().outputTokens()));
    }

    /** Says that a tool call is about to run. */
    void toolStarted(String name, String arguments) {
        tell(new RunEvent.ToolStarted(millis(), name, arguments));
    }

    /**
     * Counts one tool call that the model asked for.
     *
     * @param ran false when the tool was not run, because the model had asked for exactly this before
     * @param atMillis when the call was done, counted from the start of the run
     */
    void toolCall(String name, String arguments, String result, boolean ran, long atMillis) {
        this.toolCalls += ran ? 1 : 0;
        tell(new RunEvent.ToolFinished(atMillis, name, arguments, shortened(result), ran));
    }

    /** Puts into the trace that an answer was held back, and why. What the model wrote is not in it. */
    void heldBack(List<String> doubts) {
        tell(new RunEvent.AnswerHeldBack(millis(), List.copyOf(doubts)));
    }

    /**
     * Notes that a tool call passed its check and now waits for a person. The call is counted as a
     * tool call, because the tool ran. Its result is kept here and not told to the model.
     */
    void propose(Proposal proposal, long atMillis) {
        this.waiting = proposal;
        this.proposals++;
        this.toolCalls++;
        tell(new RunEvent.Paused(atMillis, proposal.tool(), proposal.arguments()));
    }

    /**
     * A person has decided. What the model is told about the decision becomes the result of the
     * call that made the proposal, and from here the run is a run like any other.
     */
    void decided(String told) {
        Proposal proposal = this.waiting;
        this.conversation.add(ModelWire.toolResult(proposal.callId(), told));
        // The answer is checked against this like against any tool result: an amount in the decision may be repeated.
        this.toolResults.add(told);
        this.waiting = null;
        tell(new RunEvent.ToolFinished(millis(), proposal.tool(), proposal.arguments(), shortened(told), true));
    }

    /**
     * What the caller gets from a run that waits. The run has not ended, so nobody is told that it
     * stopped; the log has one line all the same, with what the run has cost so far.
     *
     * @param answer what the customer is told while the run waits
     */
    Run pause(String answer) {
        // The time of a run that waits is the time it had worked when it was written down: the run that goes on starts there.
        long worked = (this.workedWhenWritten >= 0 ? this.workedWhenWritten : System.nanoTime() - this.started) / 1_000_000;
        log.info("LOOP run for customer {}: {} after {} model calls, {} tool calls, {} tokens, {} ms", this.customerId,
                StopReason.WAITING, this.modelCalls, this.toolCalls, tokens(), worked);
        Tasks.ended(StopReason.WAITING.name());
        return new Run(answer, StopReason.WAITING, this.modelCalls, this.toolCalls, this.inputTokens, this.outputTokens,
                worked, null, List.copyOf(this.steps));
    }

    /** The one place that knows how a run ends. */
    Run end(String answer, StopReason stop, String withheld) {
        // One line for every run, whatever became of it. This is the line an operator searches for.
        log.info("LOOP run for customer {}: {} after {} model calls, {} tool calls, {} tokens, {} ms", this.customerId,
                stop, this.modelCalls, this.toolCalls, tokens(), millis());
        tell(new RunEvent.Stopped(millis(), stop, answer));
        Tasks.ended(stop.name());
        return new Run(answer, stop, this.modelCalls, this.toolCalls, this.inputTokens, this.outputTokens, millis(),
                withheld, List.copyOf(this.steps));
    }

}
