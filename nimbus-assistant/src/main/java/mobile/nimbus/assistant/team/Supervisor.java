package mobile.nimbus.assistant.team;

import java.util.List;

import mobile.nimbus.assistant.loop.AgentLoop;
import mobile.nimbus.assistant.loop.AgentLoop.Run;
import mobile.nimbus.assistant.loop.Tool;
import org.springframework.stereotype.Component;

/**
 * A supervisor with two specialists, on the loop that this course wrote by hand. The
 * supervisor is that loop with two tools, and each tool is a specialist. So everything the
 * loop has, the supervisor has: the limits, the check on the answer, the tool calls of one
 * reply at the same time, and the events, though this design does not listen to them.
 */
@Component
public class Supervisor implements Design {

    static final String BILLS = "Answers a question about the customer's own bills: what is owed, due dates, "
            + "whether a bill is paid, and the charges on the last three bills.";

    static final String RULES = "Answers a question about Nimbus Mobile's plans, fees and rules from the policy "
            + "documents: prices of packs and add-ons, late payment, disputes, fair use, and what the codes on a bill mean.";

    private final AgentLoop supervisor;

    public Supervisor(TeamParts parts, Specialists specialists) {
        // A specialist's answer goes back to the supervisor as the words it is.
        List<Tool> tools = List.of(
                new Specialist("askBills", BILLS, (customerId, question) -> specialists.bills(customerId, question).answer()),
                new Specialist("askRules", RULES, (customerId, question) -> specialists.rules(question).answer()));
        this.supervisor = parts.loop("supervisor-v1", tools, parts.wholeBudget());
    }

    @Override
    public String name() {
        return "supervisor";
    }

    @Override
    public Reply answer(int customerId, String question) {
        Run run = this.supervisor.run(customerId, question);
        return new Reply(run.answer(), run.stop().name(), TeamParts.hops("supervisor", run));
    }

}
