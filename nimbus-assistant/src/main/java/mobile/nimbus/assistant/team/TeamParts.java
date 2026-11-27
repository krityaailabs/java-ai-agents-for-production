package mobile.nimbus.assistant.team;

import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

import mobile.nimbus.assistant.assist.ToolRefusal;
import mobile.nimbus.assistant.loop.AgentLoop;
import mobile.nimbus.assistant.loop.AgentLoop.Run;
import mobile.nimbus.assistant.loop.AgentLoop.Step;
import mobile.nimbus.assistant.loop.Budget;
import mobile.nimbus.assistant.loop.McpWire;
import mobile.nimbus.assistant.loop.Model;
import mobile.nimbus.assistant.loop.RemoteTool;
import mobile.nimbus.assistant.loop.Tool;
import mobile.nimbus.assistant.loop.ToolPins;
import mobile.nimbus.assistant.policy.PromptFiles;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The parts that every design of this section is put together from: the model, the two bill
 * tools of the tools server, the instructions, and the limits. They are held here, and not as
 * beans of their own types, because the self-service loop of section 7 takes every Tool bean
 * it finds: a new one would change what that assistant offers its model.
 */
@Component
public class TeamParts {

    /** The bill tools that the self-service host may call with its token. */
    static final List<String> BILL_TOOLS = List.of("amountDue", "recentBills");

    private final Model model;

    private final List<Tool> billTools;

    private final Function<String, String> prompts;

    private final Budget specialist;

    private final Budget whole;

    private final Set<String> ourHosts;

    private final boolean parallelTools;

    @Autowired
    public TeamParts(Model model, McpWire wire, ToolPins pins, PromptFiles prompts, Budget loop,
            @Value("${nimbus.team.max-steps}") int maxSteps, @Value("${nimbus.team.max-tokens}") int maxTokens,
            @Value("${nimbus.team.max-duration}") Duration maxDuration,
            @Value("${nimbus.loop.our-hosts:}") Set<String> ourHosts,
            @Value("${nimbus.loop.parallel-tools:true}") boolean parallelTools) {
        this(model, BILL_TOOLS.stream().<Tool>map(name -> new RemoteTool(wire, name, pins.pins().get(name))).toList(),
                prompts::text,
                // A specialist for bills is the loop of section 7 with its own limits. Nothing about it is new.
                loop,
                // The budget of the loop at the top: the whole question for the agent that does everything, and the
                // supervisor's own run for a supervisor (each specialist's run has the budget above).
                new Budget(maxSteps, maxTokens, maxDuration, loop.checkAnswers(), loop.maxRepairs()), ourHosts, parallelTools);
    }

    /** For tests: any model, any tools, any texts; no hosts of ours, and the tools of one reply run together. */
    TeamParts(Model model, List<Tool> billTools, Function<String, String> prompts, Budget specialist, Budget whole) {
        this(model, billTools, prompts, specialist, whole, Set.of(), true);
    }

    private TeamParts(Model model, List<Tool> billTools, Function<String, String> prompts, Budget specialist, Budget whole,
            Set<String> ourHosts, boolean parallelTools) {
        this.model = model;
        this.billTools = billTools;
        this.prompts = prompts;
        this.specialist = specialist;
        this.whole = whole;
        this.ourHosts = ourHosts;
        this.parallelTools = parallelTools;
    }

    List<Tool> billTools() {
        return this.billTools;
    }

    Budget specialistBudget() {
        return this.specialist;
    }

    Budget wholeBudget() {
        return this.whole;
    }

    /** Instructions are files, as in section 9: prompts/team-&lt;name&gt;.txt. */
    String instructions(String name) {
        return this.prompts.apply("team-" + name);
    }

    /**
     * A loop of section 7 for another job, made with the constructor that section 15 added for its
     * credit agent: instructions of its own, and the two settings of the self-service loop passed
     * on, so that nimbus.loop.parallel-tools and nimbus.loop.our-hosts hold here as they do there.
     * No tool of this section needs a person's approval, so no run waits and none is parked.
     *
     * @param prompt the name of the instructions: prompts/team-&lt;prompt&gt;.txt
     */
    AgentLoop loop(String prompt, List<Tool> tools, Budget budget) {
        return new AgentLoop(this.model, tools, budget, this.ourHosts, this.parallelTools, instructions(prompt), null);
    }

    /** What a model is told when a tool breaks. Nothing of the failure itself is in it. */
    static final String UNAVAILABLE = "This information cannot be fetched at the moment. Do not guess it. "
            + "Tell the customer that an adviser will get back to them.";

    /**
     * Runs one of our bill tools for a framework's loop, and returns what the model is told. Our
     * own loop turns every failure of a tool into a sentence. A framework's loop gets the same
     * sentences from here, so that what a model is told about a bill tool is the same in every
     * design. A rules specialist that fails is another matter: each design says that in a
     * sentence of its own (LangChain4j's agent and the router tell the customer that the question
     * is passed on; no code passes it to a person).
     *
     * @param arguments the arguments as the model wrote them: JSON, as text
     */
    static String told(Tool tool, String arguments, int customerId) {
        JsonNode parsed;
        try {
            parsed = JSON.readTree(arguments == null || arguments.isBlank() ? "{}" : arguments);
        }
        catch (RuntimeException unreadable) {
            return "The arguments were not valid JSON. Send them again as one JSON object.";
        }
        try {
            return tool.call(parsed, customerId);
        }
        catch (ToolRefusal refusal) {
            return refusal.getMessage();
        }
        catch (RuntimeException failed) {
            log.error("TEAM tool {} failed: {}", tool.name(), failed.toString());
            return UNAVAILABLE;
        }
    }

    /** The beginning of a text, for a line in a record of what happened. */
    static String shortened(String text) {
        return text.length() <= 60 ? text : text.substring(0, 57) + "...";
    }

    private static final Logger log = LoggerFactory.getLogger(TeamParts.class);

    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** A run of the hand-written loop as the hops of a reply: every tool call, with the start of what came back. */
    static List<String> hops(String who, Run run) {
        return run.steps().stream().filter(step -> step.kind().equals("tool")).map((Step step) -> who + " -> " + step.what()
                + " => " + step.outcome()).toList();
    }

}
