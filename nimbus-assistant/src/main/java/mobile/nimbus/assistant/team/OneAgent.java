package mobile.nimbus.assistant.team;

import java.util.ArrayList;
import java.util.List;

import mobile.nimbus.assistant.loop.AgentLoop;
import mobile.nimbus.assistant.loop.AgentLoop.Run;
import mobile.nimbus.assistant.loop.Tool;
import mobile.nimbus.assistant.policy.PolicyAnswers;
import org.springframework.stereotype.Component;

/**
 * One agent for everything: the loop of section 7 with the bill tools and the search over the
 * policy documents, and one text of instructions that holds the rules of both jobs. It is the
 * smallest change that lets the app send every question to one address.
 */
@Component
public class OneAgent implements Design {

    private final AgentLoop loop;

    public OneAgent(TeamParts parts, PolicyAnswers answers) {
        List<Tool> tools = new ArrayList<>(parts.billTools());
        tools.add(new PolicyPieces(answers));
        this.loop = new AgentLoop(parts.speaking(parts.instructions("one-v1")), tools, parts.wholeBudget());
    }

    @Override
    public String name() {
        return "one";
    }

    @Override
    public Reply answer(int customerId, String question) {
        Run run = this.loop.run(customerId, question);
        return new Reply(run.answer(), run.stop().name(), TeamParts.hops("one", run));
    }

}
