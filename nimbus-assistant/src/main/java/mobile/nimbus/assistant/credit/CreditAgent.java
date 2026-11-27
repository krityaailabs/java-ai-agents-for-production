package mobile.nimbus.assistant.credit;

import java.util.List;
import java.util.Set;

import mobile.nimbus.assistant.loop.AgentLoop;
import mobile.nimbus.assistant.loop.AgentLoop.Run;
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

    private final AgentLoop loop;

    public CreditAgent(Model model, McpWire wire, CreditSettings settings) {
        List<Tool> tools = settings.offeredTools()
            .stream()
            .<Tool>map(name -> new RemoteTool(wire, name, settings.pins().get(name)))
            .toList();
        // One more try for an answer that was held back, as in the self-service loop.
        var budget = new Budget(settings.maxSteps(), settings.maxTokens(), settings.maxDuration(), true, 1);
        this.loop = new AgentLoop(model, tools, budget, Set.of(), true, INSTRUCTIONS);
    }

    public Run handle(int customerId, String request, RunListener listener) {
        return this.loop.run(customerId, request, listener);
    }

}
