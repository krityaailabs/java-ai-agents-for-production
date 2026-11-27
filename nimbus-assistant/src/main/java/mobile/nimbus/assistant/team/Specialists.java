package mobile.nimbus.assistant.team;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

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
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * The two specialists, the same two for every design of this section. One answers from the
 * customer's bills: it is the loop of section 7, with the bill tools. The other answers from
 * our rules: it is the search and the one model call of sections 8 and 9. Neither knows who
 * asks it: a supervisor of ours, a framework's, a router, or a test.
 */
@Component
public class Specialists {

    private static final Logger log = LoggerFactory.getLogger(Specialists.class);

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final Pattern RUPEES = Pattern.compile("₹\\s?([0-9]+(?:,[0-9]+)*(?:\\.[0-9]+)?)");

    /**
     * What a specialist hands back to whoever asked it.
     *
     * @param answered false when the bills specialist's loop did not end ANSWERED (for example, it ran out of a
     *        budget, or its answer was held back), or the rules specialist found nothing. A sentence that passes the
     *        question on, written by the model itself, still ends ANSWERED
     * @param answer the specialist's words
     * @param amounts the rupee amounts in those words that the specialist vouches for: each one
     *        is a number that its own tools or documents returned
     */
    public record HandBack(boolean answered, String answer, List<BigDecimal> amounts) {

        /** The hand-back as data: the words, and beside them the amounts as numbers, which code can read. */
        public String asData() {
            ObjectNode data = JSON.createObjectNode().put("answered", this.answered).put("answer", this.answer);
            var numbers = data.putArray("amounts");
            this.amounts.forEach(numbers::add);
            return data.toString();
        }
    }

    private final AgentLoop bills;

    private final Function<String, HandBack> rules;

    /** Whether the bills specialist's loop checks its answers: only then can it vouch for an amount. */
    private final boolean checked;

    @Autowired
    public Specialists(TeamParts parts, PolicyAnswers answers, @Value("${nimbus.policies.prompt}") String prompt) {
        this(parts, question -> fromDocuments(answers, prompt, question));
    }

    /** For tests: any code can stand in for the documents. */
    Specialists(TeamParts parts, Function<String, HandBack> rules) {
        this.bills = parts.loop("bills-v1", parts.billTools(), parts.specialistBudget());
        this.rules = rules;
        this.checked = parts.specialistBudget().checkAnswers();
    }

    /** An agent: a model, two tools, and the limits and the answer check of section 7. */
    public HandBack bills(int customerId, String question) {
        Run run = this.bills.run(customerId, question);
        log.info("TEAM bills was asked \"{}\" and ended {}: {}", question, run.stop(), run.answer());
        // When that loop ended ANSWERED with its check on, the check found every amount of the answer among the
        // numbers that billing returned. The check compares numbers, not what they count: that is what this
        // specialist vouches for. With the check off, or when the loop ended any other way, it vouches for nothing.
        boolean answered = run.stop() == StopReason.ANSWERED;
        return new HandBack(answered, run.answer(), answered && this.checked ? amounts(run.answer()) : List.of());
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
        // An amount is vouched for when it stands in one of the pieces that the model was given.
        var inThePieces = new ArrayList<BigDecimal>();
        pieces.forEach(piece -> inThePieces.addAll(amounts(piece.text())));
        List<BigDecimal> vouched = amounts(answer.answer()).stream()
            .filter(amount -> inThePieces.stream().anyMatch(known -> known.compareTo(amount) == 0))
            .toList();
        return new HandBack(answer.found(), answer.answer(), vouched);
    }

    /** Every rupee amount in a text, as a number: "₹1,249.62" is 1249.62. */
    static List<BigDecimal> amounts(String text) {
        var amounts = new ArrayList<BigDecimal>();
        Matcher found = RUPEES.matcher(text);
        while (found.find()) {
            amounts.add(new BigDecimal(found.group(1).replace(",", "")));
        }
        return amounts;
    }

}
