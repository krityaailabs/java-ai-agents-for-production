package mobile.nimbus.assistant.team;

import java.time.Duration;
import java.util.List;
import java.util.function.Function;

import mobile.nimbus.assistant.assist.ToolRefusal;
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

    @Autowired
    public TeamParts(Model model, McpWire wire, ToolPins pins, PromptFiles prompts, Budget loop,
            @Value("${nimbus.team.max-steps}") int maxSteps, @Value("${nimbus.team.max-tokens}") int maxTokens,
            @Value("${nimbus.team.max-duration}") Duration maxDuration) {
        this(model, BILL_TOOLS.stream().<Tool>map(name -> new RemoteTool(wire, name, pins.pins().get(name))).toList(),
                prompts::text,
                // A specialist for bills is the loop of section 7 with its own limits. Nothing about it is new.
                loop,
                // What one question may use in all, for the agent that does everything and for a supervisor.
                new Budget(maxSteps, maxTokens, maxDuration, loop.checkAnswers(), loop.maxRepairs()));
    }

    /** For tests: any model, any tools, any texts. */
    TeamParts(Model model, List<Tool> billTools, Function<String, String> prompts, Budget specialist, Budget whole) {
        this.model = model;
        this.billTools = billTools;
        this.prompts = prompts;
        this.specialist = specialist;
        this.whole = whole;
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
     * The model, speaking with other instructions. The loop of section 7 has one text of
     * instructions, written into it. A second loop with a second job gets a model that puts its
     * own text in that place, and the loop itself stays as it is.
     */
    Model speaking(String instructions) {
        return (ignored, conversation, tools, timeout) -> this.model.call(instructions, conversation, tools, timeout);
    }

    /** What a model is told when a tool breaks. Nothing of the failure itself is in it. */
    static final String UNAVAILABLE = "This information cannot be fetched at the moment. Do not guess it. "
            + "Tell the customer that an adviser will get back to them.";

    /**
     * Runs one of our tools for a framework's loop, and returns what the model is told. Our own
     * loop turns every failure of a tool into a sentence. A framework's loop gets the same
     * sentences from here, so that the designs differ in who runs the loop and in nothing else.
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
