package mobile.nimbus.assistant.credit;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import mobile.nimbus.assistant.access.AccessTokens;
import mobile.nimbus.assistant.guard.HandOvers;
import mobile.nimbus.assistant.guard.Policies;
import mobile.nimbus.assistant.guard.Screened;
import mobile.nimbus.assistant.guard.Switches;
import mobile.nimbus.assistant.loop.AgentLoop;
import mobile.nimbus.assistant.loop.AgentLoop.Run;
import mobile.nimbus.assistant.loop.AgentLoop.StopReason;
import mobile.nimbus.assistant.loop.Budget;
import mobile.nimbus.assistant.loop.Checkpoints;
import mobile.nimbus.assistant.loop.McpWire;
import mobile.nimbus.assistant.loop.Model;
import mobile.nimbus.assistant.loop.RemoteTool;
import mobile.nimbus.assistant.loop.RunListener;
import mobile.nimbus.assistant.loop.Tool;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Project 2: the agent for a customer who wants a charge taken back. It is the loop of the
 * self-service assistant a second time, with other instructions, other tools and a budget of its
 * own. It lives in the same service as that assistant. Since section 22 it reaches the tools server
 * in a name of its own, with a token of its own.
 */
@Component
public class CreditAgent {

    static final String INSTRUCTIONS = """
            You handle requests from Nimbus Mobile customers, in the self-service app, who want a charge on one \
            of their own bills taken back. Nobody checks your answer before the customer reads it. \
            Look at the customer's bills first. A credit is for one charge that is on a bill, and never for more \
            than that charge. Use the tools for everything you say about bills and credits. \
            Amounts are in Indian rupees; write them with the rupee sign. \
            If the request is not about a charge on a bill, or the tools cannot do what is asked, say that you \
            will pass it on to an adviser. Reply in at most three short sentences, with no markdown.""";

    /**
     * What came of one request.
     *
     * @param reference the name under which the request waits for a person; null when it does not wait
     */
    public record Handled(String reference, Run run) {
    }

    private final AgentLoop loop;

    /** Section 17: where the runs are written down while they work. Null in the tests of section 15. */
    private final Runs runs;

    /**
     * Section 22: in the service, the agent reaches the tools server in its own name, with a token of its own,
     * and not with the self-service assistant's.
     */
    @Autowired
    public CreditAgent(Model model, @Value("${nimbus.tools.url:http://localhost:8085/mcp}") String tools,
            @Value("${nimbus.tools.timeout:3s}") Duration timeout, @Qualifier("creditAgentTokens") AccessTokens tokens,
            CreditSettings settings, Credits credits, Runs runs, HandOvers handOvers, Switches switches) {
        this(model, new McpWire(tools, timeout, tokens, "nimbus-credit-agent"), settings, credits, runs, handOvers, switches);
    }


    public CreditAgent(Model model, McpWire wire, CreditSettings settings, Credits credits, HandOvers handOvers, Switches switches) {
        this(model, wire, settings, credits, null, handOvers, switches);
    }

    /** Section 17: the proposals, to see whether a run that is taken over had parked its proposal already. */
    private final Credits credits;

    public CreditAgent(Model model, McpWire wire, CreditSettings settings, Credits credits, Runs runs, HandOvers handOvers,
            Switches switches) {
        this.runs = runs;
        this.credits = credits;
        List<Tool> tools = settings.offeredTools()
            .stream()
            .<Tool>map(name -> new RemoteTool(wire, name, settings.pins().get(name), settings.approvalTools().contains(name)))
            .toList();
        // One more try for an answer that was held back, as in the self-service loop.
        var budget = new Budget(settings.maxSteps(), settings.maxTokens(), settings.maxDuration(), true, 1);
        // Every model call of this agent asks its own switch too, so that it can be stopped alone.
        this.loop = new AgentLoop(switches.guarded(Switches.CREDITS, model), tools, budget, Set.of(), true, INSTRUCTIONS, credits,
                // And so does a proposal: one that the model asked for before the press is not made after it.
                new Policies(handOvers, () -> switches.on(Switches.MODEL) && switches.on(Switches.CREDITS)));
    }

    /**
     * Goes on with a run that waited, now that a person has decided.
     *
     * @param decision what the model is told
     */
    public Run resume(String run, String decision, RunListener listener) {
        return this.loop.resume(run, decision, listener);
    }

    /**
     * @param request what the customer wrote, as the screen let it through. There is no way in with a text that no
     *        screen has seen: a door that forgets the screen does not compile. What the screen found in it that looks
     *        like words for the model goes into the run, and with a proposal to the adviser.
     */
    public Handled handle(int customerId, Screened request, RunListener listener) {
        // The run gets its name before it starts. If it has to wait, the customer is given that name.
        String runId = UUID.randomUUID().toString();
        if (this.runs == null) {
            Run run = this.loop.run(runId, customerId, passed(request), request.signs(), listener, Checkpoints.NONE);
            return new Handled(run.stop() == StopReason.WAITING ? runId : null, run);
        }
        // Section 17: written down before every model call, under an owner that is this execution.
        String owner = Runs.newOwner();
        Run run = this.loop.run(runId, customerId, passed(request), request.signs(), listener, this.runs.of(owner));
        if (!this.runs.ended(runId, owner, run)) {
            // Taken over during its last step: the other execution gives the answer, not this one.
            throw new Runs.TakenOver(runId);
        }
        return new Handled(run.stop() == StopReason.WAITING ? runId : null, run);
    }

    /** Section 17: a run whose row was written before it began, under the app's name for the request. */
    Handled handle(String runId, String owner, int customerId, Screened request, RunListener listener) {
        Run run = this.loop.run(runId, customerId, passed(request), request.signs(), listener, this.runs.of(owner));
        if (!this.runs.ended(runId, owner, run)) {
            // Taken over during its last step: the other execution gives the answer, not this one.
            throw new Runs.TakenOver(runId);
        }
        return new Handled(run.stop() == StopReason.WAITING ? runId : null, run);
    }

    /** The text of a request that the screen let through. A refused one never becomes a run. */
    private static String passed(Screened request) {
        if (request.refused()) {
            throw new IllegalArgumentException("A request that the screen refused cannot be run");
        }
        return request.text();
    }

    /** Section 17: goes on with a run that another execution wrote down and did not finish, as its new owner. */
    Run goOn(Runs.Kept kept, RunListener listener) {
        Optional<Credits.Credit> parked = this.credits == null ? Optional.empty() : this.credits.find(kept.id());
        // The execution that died may have parked its proposal after its last write. Then the run waits for a person, as
        // that one did: going on would ask the model again, and a model need not answer the same way twice.
        Run run = parked.isPresent()
                ? new Run(Credits.sentence(parked.get()), StopReason.WAITING, 0, 0, 0, 0, 0, null, java.util.List.of())
                : this.loop.goOn(kept.state(), listener, this.runs.of(kept.owner()));
        if (!this.runs.ended(kept.id(), kept.owner(), run)) {
            throw new Runs.TakenOver(kept.id());
        }
        return run;
    }

    /**
     * Section 17: what a run is said to have come to when the job ended it without an answer: it died before anything of
     * it was written down, or it was taken over too often. Nobody looks at such a run, so the sentence promises nothing
     * but what is true, and SameRequest gives it the status NOT_ANSWERED, so that an app knows to send a new request.
     */
    public static final String NOT_ANSWERED = "Your request was not answered, and nothing was changed on your bill. "
            + "Please send it again as a new request.";

    static Run notAnswered() {
        return new Run(NOT_ANSWERED, StopReason.BROKEN, 0, 0, 0, 0, 0, null, java.util.List.of());
    }

    /**
     * Section 17: ends a run that cannot go on, as its new owner. If the execution that died had parked its proposal, the run
     * waits for a person, as that one did; otherwise it was not answered, and nothing was changed.
     */
    void giveUp(Runs.Kept kept) {
        Optional<Credits.Credit> parked = this.credits == null ? Optional.empty() : this.credits.find(kept.id());
        this.runs.ended(kept.id(), kept.owner(), parked.isPresent()
                ? new Run(Credits.sentence(parked.get()), StopReason.WAITING, 0, 0, 0, 0, 0, null, java.util.List.of())
                : notAnswered());
    }

}
