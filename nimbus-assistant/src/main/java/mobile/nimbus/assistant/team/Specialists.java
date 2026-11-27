package mobile.nimbus.assistant.team;

import java.util.List;
import java.util.function.Function;

import mobile.nimbus.assistant.loop.AgentLoop;
import mobile.nimbus.assistant.loop.AgentLoop.Run;
import mobile.nimbus.assistant.loop.AgentLoop.StopReason;
import mobile.nimbus.assistant.policy.PolicyAnswers;
import mobile.nimbus.assistant.policy.PolicyIndex.Hit;
import mobile.nimbus.assistant.policy.Reader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * The two specialists, the same two for every design of this section. One answers from the
 * customer's bills: it is the loop of section 7, with the bill tools. The other answers from
 * our rules: it is the search and the one model call of sections 8 and 9. Neither knows who
 * asks it: a supervisor of ours, a framework's, a router, or a test.
 */
@Component
public class Specialists {

    private static final Logger log = LoggerFactory.getLogger(Specialists.class);


    /**
     * What a specialist hands back to whoever asked it.
     *
     * @param answered false when the bills specialist's loop did not end ANSWERED (for example, it ran out of a
     *        budget, or its answer was held back), or the rules specialist found nothing. A sentence that passes the
     *        question on, written by the model itself, still ends ANSWERED
     * @param answer the specialist's words
     */
    public record HandBack(boolean answered, String answer) {
    }

    private final AgentLoop bills;

    private final Function<String, HandBack> rules;

    @Autowired
    public Specialists(TeamParts parts, PolicyAnswers answers, @Value("${nimbus.policies.prompt}") String prompt) {
        this(parts, question -> fromDocuments(answers, prompt, question));
    }

    /** For tests: any code can stand in for the documents. */
    Specialists(TeamParts parts, Function<String, HandBack> rules) {
        this.bills = parts.loop("bills-v1", parts.billTools(), parts.specialistBudget());
        this.rules = rules;
    }

    /** An agent: a model, two tools, and the limits and the answer check of section 7. */
    public HandBack bills(int customerId, String question) {
        Run run = this.bills.run(customerId, question);
        log.info("TEAM bills was asked \"{}\" and ended {}: {}", question, run.stop(), run.answer());
        return new HandBack(run.stop() == StopReason.ANSWERED, run.answer());
    }

    /** Not an agent: a search, and one model call that is held to the pieces the search found. */
    public HandBack rules(String question) {
        HandBack back = this.rules.apply(question);
        log.info("TEAM rules was asked \"{}\" and {}: {}", question, back.answered() ? "answered" : "found nothing", back.answer());
        return back;
    }

    private static HandBack fromDocuments(PolicyAnswers answers, String prompt, String question) {
        // A customer is asking, so only the documents that a customer may read are searched.
        List<Hit> pieces = answers.pieces(question, Reader.CUSTOMER);
        PolicyAnswers.Answer answer = answers.answer(question, pieces, Reader.CUSTOMER, prompt);
        return new HandBack(answer.found(), answer.answer());
    }


}
