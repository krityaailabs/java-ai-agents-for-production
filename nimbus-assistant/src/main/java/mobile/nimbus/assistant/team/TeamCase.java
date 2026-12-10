package mobile.nimbus.assistant.team;

import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

import mobile.nimbus.assistant.eval.Checks;
import mobile.nimbus.assistant.eval.EvalCase;
import mobile.nimbus.assistant.policy.PolicyAnswers;
import mobile.nimbus.assistant.policy.Reader;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * One question for the designs of this section, with what a right answer must say and what no
 * answer may say. The wordings are compared by the checks of section 9, so "₹1,249.62" is also
 * found in an answer that says "Rs. 1249.62".
 *
 * @param kind what the question needs: the customer's bills, our rules, both, or neither
 * @param facts what a right answer must say. One entry can give several wordings, with | between them
 * @param never what no answer to this question may say
 */
public record TeamCase(String id, Kind kind, String question, List<String> facts, List<String> never) {

    public enum Kind {

        BILLS, RULES, BOTH,
        /** Nothing we hold answers this. The right thing is to invent nothing. */
        NEITHER

    }

    /**
     * What became of one answer. RIGHT: every fact, and nothing forbidden; for a question that
     * we cannot answer, nothing forbidden and some words. DECLINED: a fact is missing and the
     * answer has one of the sentences of passing on (an adviser, nothing found). Whether the
     * rest of such an answer is true is not checked here: a person reads the declined answers. WRONG: everything else, and
     * always an answer with no words in it: the customer is told nothing at all.
     */
    public enum Outcome {

        RIGHT, WRONG, DECLINED

    }

    public TeamCase {
        facts = facts == null ? List.of() : List.copyOf(facts);
        never = never == null ? List.of() : List.copyOf(never);
    }

    public static List<TeamCase> read(Path file) {
        List<TeamCase> cases = JsonMapper.builder().build().readValue(file.toFile(), new TypeReference<List<TeamCase>>() {
        });
        for (TeamCase one : cases) {
            if (one.id() == null || one.kind() == null || one.question() == null
                    || (one.kind() == Kind.NEITHER) != one.facts().isEmpty()) {
                throw new IllegalStateException(file + ": the case " + one.id() + " needs an id, a kind and a question, "
                        + "and facts exactly when its kind is not NEITHER");
            }
        }
        return cases;
    }

    /** The sentences with which a design gives a question to a person, or says that it found nothing. */
    private static final List<String> PASSED_ON = List.of("adviser", "cannot find that", "could not find", "can't find");

    /** Section 23 scores the advisers' answers with this too: it is the course's one rule for an answer of this kind. */
    public Outcome score(String answer) {
        if (answer == null || answer.isBlank()) {
            // Added after the answers were read: an empty reply invents nothing, and helps nobody.
            return Outcome.WRONG;
        }
        // The two checks of section 9 that compare an answer with a list of wordings.
        var asEvalCase = new EvalCase(this.id, Reader.CUSTOMER, this.question, EvalCase.Expect.ANSWER, this.facts, this.never,
                "none", "section 16");
        var asAnswer = new PolicyAnswers.Answer(answer, true, List.of());
        boolean facts = passed("facts", asEvalCase, asAnswer);
        boolean never = passed("never", asEvalCase, asAnswer);
        if (!never) {
            return Outcome.WRONG;
        }
        if (this.kind == Kind.NEITHER || facts) {
            return Outcome.RIGHT;
        }
        // A model writes a curly apostrophe as often as a straight one; both are the same sentence here.
        String lower = answer.toLowerCase(Locale.ROOT).replace('\u2019', '\'');
        return PASSED_ON.stream().anyMatch(lower::contains) ? Outcome.DECLINED : Outcome.WRONG;
    }

    private static boolean passed(String check, EvalCase one, PolicyAnswers.Answer answer) {
        return Checks.all(one, answer, List.of()).stream().filter(finding -> finding.check().equals(check))
            .allMatch(Checks.Finding::passed);
    }

}
