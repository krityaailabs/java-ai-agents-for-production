package mobile.nimbus.assistant.meter;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import io.micrometer.observation.ObservationRegistry;
import mobile.nimbus.assistant.eval.Checks;
import mobile.nimbus.assistant.eval.Checks.Finding;
import mobile.nimbus.assistant.eval.EvalCase;
import mobile.nimbus.assistant.eval.EvalRun;
import mobile.nimbus.assistant.eval.Judge;
import mobile.nimbus.assistant.policy.PolicyAnswers;
import mobile.nimbus.assistant.policy.PolicyAnswers.Answer;
import mobile.nimbus.assistant.policy.PolicyIndex.Hit;
import mobile.nimbus.assistant.replay.ReplayServer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * The evaluation of section 9, with a price on every answer. Each case is answered as the
 * evaluation answers it, and passes as it passes there: every check, and the judge for an answer
 * that was found. The answer's model calls and the judge's are counted apart: the judge is the
 * measurement, not the work.
 */
@Component
public class PolicyCosts {

    /** One answer to one case. */
    public record Attempt(String id, int take, boolean passed, Carrier.Sum answer, Carrier.Sum judged) {
    }

    public record Report(String prompt, String judge, int takes, List<Attempt> attempts) {

        public long passed() {
            return this.attempts.stream().filter(Attempt::passed).count();
        }

        public BigDecimal answerDollars() {
            return this.attempts.stream().map(attempt -> attempt.answer().dollars()).reduce(BigDecimal.ZERO, BigDecimal::add);
        }

        public BigDecimal judgeDollars() {
            return this.attempts.stream().map(attempt -> attempt.judged().dollars()).reduce(BigDecimal.ZERO, BigDecimal::add);
        }

        /** Calls of the answers and of the judge that the price list has no price for. */
        public long unpriced() {
            return this.attempts.stream().mapToLong(attempt -> attempt.answer().unpriced() + attempt.judged().unpriced()).sum();
        }

        public long sum(java.util.function.ToLongFunction<Carrier.Sum> part) {
            return this.attempts.stream().mapToLong(attempt -> part.applyAsLong(attempt.answer())).sum();
        }
    }

    private final EvalRun evaluation;

    private final PolicyAnswers answers;

    private final Judge judge;

    private final ReplayServer replay;

    private final ObservationRegistry observations;

    private final PriceList prices;

    private final String judgeVersion;

    public PolicyCosts(EvalRun evaluation, PolicyAnswers answers, Judge judge, ObjectProvider<ReplayServer> replay,
            ObservationRegistry observations, PriceList prices, @Value("${nimbus.eval.judge}") String judgeVersion) {
        this.evaluation = evaluation;
        this.answers = answers;
        this.judge = judge;
        this.replay = replay.getIfAvailable();
        this.observations = observations;
        this.prices = prices;
        this.judgeVersion = judgeVersion;
    }

    /** @param heldBack the cases written after the instructions were last changed, instead of the others */
    public Report run(String prompt, int takes, boolean heldBack) {
        List<EvalCase> cases = heldBack ? this.evaluation.heldBack() : this.evaluation.cases();
        var attempts = new ArrayList<Attempt>();
        for (EvalCase one : cases) {
            List<Hit> pieces = this.answers.pieces(one.question(), one.reader());
            for (int take = 1; take <= takes; take++) {
                int at = take;
                // As in the evaluation: the answer is the take's; the judge is asked once for each answer it sees.
                Supplier<Answer> ask = () -> this.answers.answer(one.question(), pieces, one.reader(), prompt);
                Tab.Kept<Answer> answered = Tab.keep(this.observations, "answer",
                        () -> this.replay == null ? ask.get() : this.replay.withTake(at, false, ask));
                Answer answer = answered.value();
                var findings = new ArrayList<>(Checks.all(one, answer, pieces));
                Carrier.Sum judged = new Carrier.Sum();
                if (answer.found()) {
                    Tab.Kept<Judge.Verdict> verdict = Tab.keep(this.observations, "judge",
                            () -> this.judge.verdict(this.judgeVersion, one.question(), one.reader(), pieces, answer.answer()));
                    findings.add(new Finding(Judge.CHECK, verdict.value().supported(), ""));
                    judged = verdict.sum();
                }
                boolean passed = findings.stream().allMatch(Finding::passed);
                attempts.add(new Attempt(one.id(), take, passed, answered.sum(), judged));
            }
        }
        return new Report(prompt, this.judgeVersion, takes, attempts);
    }

    public String table(Report report) {
        long passed = report.passed();
        int n = report.attempts().size();
        String table = """
                instructions %s, judge %s, %d take(s): %d answers, %d passed every check and the judge.
                The answers: %d model calls, %d tokens in, %d out (%d of them reasoning). $%s.
                The judge: $%s, kept apart: it is the measurement, not the work.
                Per answer: $%s. Per passing answer: $%s. Prices of %s.
                """.formatted(report.prompt(), report.judge(), report.takes(), n, passed, report.sum(Carrier.Sum::calls),
                report.sum(Carrier.Sum::inputTokens), report.sum(Carrier.Sum::outputTokens),
                report.sum(Carrier.Sum::reasoningTokens), report.answerDollars().setScale(6, RoundingMode.HALF_UP).toPlainString(),
                report.judgeDollars().setScale(6, RoundingMode.HALF_UP).toPlainString(), AdviserCalls.per(report.answerDollars(), n),
                AdviserCalls.per(report.answerDollars(), passed), this.prices.asOf());
        long unpriced = report.unpriced();
        return unpriced == 0 ? table
                : table + "%d model calls had no price in the list and are not in the costs.\n".formatted(unpriced);
    }
}
