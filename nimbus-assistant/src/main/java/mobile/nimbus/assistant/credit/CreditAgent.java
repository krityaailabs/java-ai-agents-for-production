package mobile.nimbus.assistant.credit;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import mobile.nimbus.assistant.loop.AgentLoop;
import mobile.nimbus.assistant.loop.AgentLoop.Run;
import mobile.nimbus.assistant.loop.AgentLoop.StopReason;
import mobile.nimbus.assistant.loop.Budget;
import mobile.nimbus.assistant.loop.McpWire;
import mobile.nimbus.assistant.loop.Model;
import mobile.nimbus.assistant.loop.RemoteTool;
import mobile.nimbus.assistant.loop.RunListener;
import mobile.nimbus.assistant.loop.Tool;
import org.springframework.stereotype.Component;

/**
 * Project 2: the agent for a customer who wants a charge taken back. It is the loop of the
 * self-service assistant a second time, with other instructions, other tools and a budget of its
 * own. It is the same host as that assistant, and reaches the tools server with the same token.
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

    public CreditAgent(Model model, McpWire wire, CreditSettings settings, Credits credits) {
        List<Tool> tools = settings.offeredTools()
            .stream()
            .<Tool>map(name -> new RemoteTool(wire, name, settings.pins().get(name), settings.approvalTools().contains(name)))
            .toList();
        // One more try for an answer that was held back, as in the self-service loop.
        var budget = new Budget(settings.maxSteps(), settings.maxTokens(), settings.maxDuration(), true, 1);
        this.loop = new AgentLoop(model, tools, budget, Set.of(), true, INSTRUCTIONS, credits);
    }

    /**
     * Goes on with a run that waited, now that a person has decided.
     *
     * @param decision what the model is told
     */
    public Run resume(String run, String decision, RunListener listener) {
        return this.loop.resume(run, decision, listener);
    }

    public Handled handle(int customerId, String request, RunListener listener) {
        // The run gets its name before it starts. If it has to wait, the customer is given that name.
        String runId = UUID.randomUUID().toString();
        Run run = this.loop.run(runId, customerId, request, listener);
        return new Handled(run.stop() == StopReason.WAITING ? runId : null, run);
    }

}
