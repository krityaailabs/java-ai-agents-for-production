package mobile.nimbus.assistant.team;

import java.util.ArrayList;
import java.util.List;

import mobile.nimbus.assistant.loop.AgentLoop;
import mobile.nimbus.assistant.loop.AgentLoop.Run;
import mobile.nimbus.assistant.loop.Tool;
import mobile.nimbus.assistant.policy.PolicyAnswers;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * One agent for everything: the loop of section 7 with the bill tools and the search over the
 * policy documents, and one text of instructions that holds the rules of both jobs. It is the
 * smallest change that lets the app send every question to one address.
 */
@Component
public class OneAgent implements Design {

    private final AgentLoop loop;

    /**
     * @param pieces "words": the extracts reach the model as text, so the answer check knows none of
     *        their amounts. "data": as JSON, with their amounts as numbers
     */
    public OneAgent(TeamParts parts, PolicyAnswers answers, @Value("${nimbus.team.one.pieces}") String pieces) {
        List<Tool> tools = new ArrayList<>(parts.billTools());
        tools.add(new PolicyPieces(answers, switch (pieces) {
            case "data" -> true;
            case "words" -> false;
            default -> throw new IllegalArgumentException("nimbus.team.one.pieces is words or data, not " + pieces);
        }));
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
