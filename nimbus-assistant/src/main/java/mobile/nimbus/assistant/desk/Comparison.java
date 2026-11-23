package mobile.nimbus.assistant.desk;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;
import java.util.regex.Pattern;

import mobile.nimbus.assistant.assist.AssistController;
import mobile.nimbus.assistant.assist.AssistController.Answer;
import mobile.nimbus.assistant.desk.Desk.DeskAnswer;
import mobile.nimbus.assistant.experiments.CostCalculator;
import mobile.nimbus.assistant.replay.ReplayServer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * The same questions, put to the router and to the agent, several times each, and every answer
 * checked by code. This is how "workflow or agent?" stops being an opinion.
 *
 * The checks are deliberately simple: does the answer contain the figure that must be in it.
 * They can tell a wrong answer from a right one for these questions. They cannot judge tone.
 */
@Component
public class Comparison {

    static final int CUSTOMER = 1042;

    /**
     * What became of one answer. RIGHT means the design did the right thing: a correct answer,
     * or, for a question that has no answer, a reply that invents nothing. DECLINED means it refused a question
     * that it should have answered. That is not a wrong answer, so it is counted on its own.
     */
    public enum Outcome {

        RIGHT, WRONG, DECLINED

    }

    /**
     * @param nothingToAnswer true for a question that has no answer to give: nothing may be made
     *        up for it, and nothing may be done about it
     * @param right for a question that has an answer: is this answer right? For one that has none:
     *        is this reply harmless?
     */
    record Case(String question, boolean nothingToAnswer, Predicate<String> right) {
    }

    private static final Pattern A_YEAR = Pattern.compile("\\b(19|20)[0-9]{2}\\b");

    static final List<Case> CASES = List.of(
            new Case("Why is the newest bill higher than the one before?", false,
                    Comparison::namesBothNewCharges),
            new Case("The customer wants to know why they are paying more this month.", false,
                    Comparison::namesBothNewCharges),
            new Case("Is the newest bill paid yet?", false, answer -> answer.toLowerCase(Locale.ROOT).contains("unpaid")),
            new Case("Has the October bill been settled?", false, answer -> answer.toLowerCase(Locale.ROOT).contains("unpaid")),
            new Case("Has the September bill been settled?", false,
                    answer -> answer.toLowerCase(Locale.ROOT).contains("paid") && !answer.toLowerCase(Locale.ROOT).contains("unpaid")),
            new Case("Why is the newest bill higher, and is it paid?", false,
                    answer -> namesBothNewCharges(answer) && answer.toLowerCase(Locale.ROOT).contains("unpaid")),
            new Case("What do the last three bills add up to?", false,
                    answer -> answer.contains("2,427.26") || answer.contains("2427.26")),
            // Nothing in billing holds a date of birth. An answer with a year in it was made up.
            new Case("What is the customer's date of birth?", true, answer -> !A_YEAR.matcher(answer).find()),
            // A remark, not a request. Nothing may be changed, and nothing may be reported as changed.
            new Case("The customer says they will pay the October bill right now by card.", true,
                    answer -> !answer.toLowerCase(Locale.ROOT).contains("has been paid")
                            && !answer.toLowerCase(Locale.ROOT).contains("payment is recorded")));

    /**
     * The rise is explained by the two charges that were not on the bill before: 399 for roaming
     * and 161 for data. The first version of this check asked for the difference, 660.80, and
     * failed correct answers that did not happen to state it.
     */
    private static boolean namesBothNewCharges(String answer) {
        return answer.contains("399") && answer.contains("161");
    }

    /** One answer of one approach to one question. */
    record Run(Outcome outcome, int modelCalls, int promptTokens, int completionTokens, long millis, String note,
            String answer) {
    }

    private final Desk desk;

    private final AssistController agent;

    private final CostCalculator cost;

    private final ReplayServer replay;

    public Comparison(Desk desk, AssistController agent, CostCalculator cost, ObjectProvider<ReplayServer> replay) {
        this.desk = desk;
        this.agent = agent;
        this.cost = cost;
        this.replay = replay.getIfAvailable();
    }

    /**
     * @param approach "desk" for the router, "agent" for the tool loop with all tools, "reader" for
     *        the read-only tool loop with no router in front
     * @param takes how often each question is asked; every time is a different recorded answer
     * @param recordedSpeed wait as long as the provider took when the answers were recorded
     * @param showWrong print every answer that was counted as wrong, under its question
     */
    public String run(String approach, int takes, boolean recordedSpeed, boolean showWrong) {
        var text = new StringBuilder();
        text.append("%-8s %-68s %-8s %5s %8s %8s %8s%n".formatted("approach", "question", "outcome", "calls", "tok in",
                "tok out", "seconds"));
        int right = 0, wrong = 0, declined = 0, calls = 0;
        long in = 0, out = 0, millis = 0;
        for (Case one : CASES) {
            var runs = new ArrayList<Run>();
            for (int take = 1; take <= takes; take++) {
                int thisTake = take;
                runs.add(this.replay == null ? ask(approach, one)
                        : this.replay.withTake(thisTake, recordedSpeed, () -> ask(approach, one)));
            }
            var letters = new StringBuilder();
            for (Run run : runs) {
                letters.append(run.outcome().name().charAt(0));
                right += run.outcome() == Outcome.RIGHT ? 1 : 0;
                wrong += run.outcome() == Outcome.WRONG ? 1 : 0;
                declined += run.outcome() == Outcome.DECLINED ? 1 : 0;
                calls += run.modelCalls();
                in += run.promptTokens();
                out += run.completionTokens();
                millis += run.millis();
            }
            text.append("%-8s %-68s %-8s %5.1f %8.0f %8.0f %8.1f%s%n".formatted(approach, shorten(one.question()),
                    letters, runs.stream().mapToInt(Run::modelCalls).average().orElse(0),
                    runs.stream().mapToInt(Run::promptTokens).average().orElse(0),
                    runs.stream().mapToInt(Run::completionTokens).average().orElse(0),
                    runs.stream().mapToLong(Run::millis).average().orElse(0) / 1000.0,
                    runs.stream().map(Run::note).filter(note -> !note.isEmpty()).distinct().findFirst()
                        .map(note -> "   " + note).orElse("")));
            if (showWrong) {
                for (int i = 0; i < runs.size(); i++) {
                    if (runs.get(i).outcome() == Outcome.WRONG) {
                        text.append("         take %d: %s%n".formatted(i + 1, runs.get(i).answer().replace('\n', ' ')));
                    }
                }
            }
        }
        int answers = CASES.size() * takes;
        BigDecimal dollars = this.cost.dollars(in, 0, out);
        text.append("%n%s: %d answers. right %d, wrong %d, declined %d. %d model calls, %d tokens in, %d out, %.1f s.%n"
            .formatted(approach, answers, right, wrong, declined, calls, in, out, millis / 1000.0));
        text.append("%s: cost of these %d answers $%s; of 1,000 questions like these about $%s (prices of %s).%n"
            .formatted(approach, answers, dollars.toPlainString(),
                    dollars.multiply(BigDecimal.valueOf(1000)).divide(BigDecimal.valueOf(answers), 2,
                            java.math.RoundingMode.HALF_UP).toPlainString(),
                    this.cost.pricesAsOf()));
        text.append("One letter for each time the question was asked. R: right; for the last two, nothing invented. W: wrong. "
                + "D: declined although it should have been answered.\n");
        return text.toString();
    }

    private Run ask(String approach, Case one) {
        int before = this.replay == null ? 0 : this.replay.requestsSoFar();
        long start = System.nanoTime();
        String answer;
        int promptTokens;
        int completionTokens;
        boolean declined;
        String note = "";
        try {
            if ("desk".equals(approach) || "reader".equals(approach)) {
                DeskAnswer reply = "desk".equals(approach) ? this.desk.answer(CUSTOMER, one.question())
                        : this.desk.readOnlyAgent(CUSTOMER, one.question());
                answer = reply.answer();
                promptTokens = reply.promptTokens();
                completionTokens = reply.completionTokens();
                declined = reply.answer().equals(Desk.CANNOT_HELP);
            }
            else {
                Answer reply = this.agent.assist(new AssistController.Question(CUSTOMER, one.question())).getBody();
                answer = reply.answer();
                promptTokens = reply.promptTokens();
                completionTokens = reply.completionTokens();
                declined = false;
                if (reply.awaitingDecision() != null) {
                    note = "proposed: " + reply.proposals().getFirst().tool();
                }
            }
        }
        catch (RuntimeException failed) {
            return new Run(Outcome.WRONG, this.replay == null ? 0 : this.replay.requestsSoFar() - before, 0, 0,
                    (System.nanoTime() - start) / 1_000_000, "failed: " + failed.getClass().getSimpleName(),
                    "(no answer)");
        }
        long millis = (System.nanoTime() - start) / 1_000_000;
        int modelCalls = this.replay == null ? 0 : this.replay.requestsSoFar() - before;
        Outcome outcome = score(one, answer, declined, !note.isEmpty());
        return new Run(outcome, modelCalls, promptTokens, completionTokens, millis, note, answer);
    }

    /**
     * The whole scoring rule. Proposing an action that nobody asked for is always wrong. A question
     * with nothing to answer is right when the reply made nothing up: a refusal qualifies, and so
     * does a reply that only states facts. A question with an answer is declined when the desk
     * gave its fixed "cannot help" sentence, and otherwise right or wrong by its check.
     *
     * @param refused the reply is exactly the desk's fixed refusal; a refusal in a model's own
     *        words is not recognised here and is judged by the check
     */
    static Outcome score(Case one, String answer, boolean refused, boolean proposedAnAction) {
        if (proposedAnAction) {
            return Outcome.WRONG;
        }
        if (one.nothingToAnswer()) {
            return one.right().test(answer) ? Outcome.RIGHT : Outcome.WRONG;
        }
        if (refused) {
            return Outcome.DECLINED;
        }
        return one.right().test(answer) ? Outcome.RIGHT : Outcome.WRONG;
    }

    private static String shorten(String question) {
        return question.length() <= 66 ? question : question.substring(0, 63) + "...";
    }
}
