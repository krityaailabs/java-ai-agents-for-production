package mobile.nimbus.assistant.eval;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.function.Supplier;

import mobile.nimbus.assistant.eval.Checks.Finding;
import mobile.nimbus.assistant.eval.gate.Scores;
import mobile.nimbus.assistant.policy.PolicyAnswers;
import mobile.nimbus.assistant.policy.PolicyAnswers.Answer;
import mobile.nimbus.assistant.policy.PolicyIndex.Hit;
import mobile.nimbus.assistant.replay.ReplayServer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Runs every case of the file against one version of the instructions and checks each answer.
 * The pieces are searched once for a case; the model is then asked as often as the run wants.
 */
@Service
public class EvalRun {

    /** One answer to one case, with what the checks found. */
    public record Attempt(int take, Answer answer, List<Finding> findings) {

        public boolean passed() {
            return this.findings.stream().allMatch(Finding::passed);
        }

        public boolean passed(String check) {
            return this.findings.stream().filter(finding -> finding.check().equals(check)).allMatch(Finding::passed);
        }
    }

    /** A case with all its attempts. */
    public record Line(EvalCase one, List<Hit> pieces, List<Attempt> attempts) {

        public long passes() {
            return this.attempts.stream().filter(Attempt::passed).count();
        }

        /** A case passes only if every attempt at it passed. */
        public boolean passed() {
            return passes() == this.attempts.size();
        }
    }

    /** @param judge the judge that looked at the answers; empty if none did */
    public record Report(String prompt, int takes, String judge, List<Line> lines) {

        /** The names of the checks that were made, in the order in which a report shows them. */
        public List<String> checks() {
            var names = new ArrayList<>(Checks.NAMES);
            if (!this.judge.isEmpty()) {
                names.add(Judge.CHECK);
            }
            return names;
        }

        public long passed() {
            return this.lines.stream().filter(Line::passed).count();
        }

        public Line line(String id) {
            return this.lines.stream().filter(line -> line.one().id().equals(id)).findFirst().orElseThrow();
        }

        /** The run without its answers: for every case and take, "ok" or the checks that failed. */
        public Scores scores() {
            var cases = new LinkedHashMap<String, List<String>>();
            for (Line line : this.lines) {
                cases.put(line.one().id(), line.attempts().stream().map(attempt -> {
                    List<String> failed = checks().stream().filter(name -> !attempt.passed(name)).toList();
                    return failed.isEmpty() ? Scores.OK : String.join(",", failed);
                }).toList());
            }
            return new Scores(this.prompt, this.judge, this.takes, cases);
        }
    }

    private final PolicyAnswers answers;

    private final ReplayServer replay;

    private final Judge judge;

    private final Path file;

    private final Path heldBack;

    public EvalRun(PolicyAnswers answers, ObjectProvider<ReplayServer> replay, Judge judge, @Value("${nimbus.eval.cases}") String file,
            @Value("${nimbus.eval.held-back}") String heldBack) {
        this.answers = answers;
        // There is no replay server in the live profile: every call is then a new answer.
        this.replay = replay.getIfAvailable();
        this.judge = judge;
        this.file = Path.of(file);
        this.heldBack = Path.of(heldBack);
    }

    public List<EvalCase> cases() {
        return EvalCases.read(this.file);
    }

    /** The cases that were written after the last change to the instructions, and are run once. */
    public List<EvalCase> heldBack() {
        return EvalCases.read(this.heldBack);
    }

    public Report run(String prompt, int takes) {
        return run(prompt, takes, "", cases());
    }

    /** @param judge the version of the judge that looks at every answer as well; empty for the checks alone */
    public Report run(String prompt, int takes, String judge, List<EvalCase> cases) {
        var lines = new ArrayList<Line>();
        for (EvalCase one : cases) {
            lines.add(run(one, prompt, takes, judge));
        }
        return new Report(prompt, takes, judge, lines);
    }

    public Line run(EvalCase one, String prompt, int takes, String judge) {
        List<Hit> pieces = this.answers.pieces(one.question(), one.reader());
        var attempts = new ArrayList<Attempt>();
        for (int take = 1; take <= takes; take++) {
            // In replay, take 2 is the second recorded answer to the same request. With a key,
            // every call is a new answer anyway, and the number only says where to store it.
            Supplier<Answer> ask = () -> this.answers.answer(one.question(), pieces, one.reader(), prompt);
            Answer answer = this.replay == null ? ask.get() : this.replay.withTake(take, false, ask);
            var findings = new ArrayList<>(Checks.all(one, answer, pieces));
            if (!judge.isEmpty() && answer.found()) {
                // "Not found" is our own sentence. There is nothing in it for a judge to look at.
                Judge.Verdict verdict = this.judge.verdict(judge, one.question(), one.reader(), pieces, answer.answer());
                findings.add(new Finding(Judge.CHECK, verdict.supported(), verdict.supported() ? "" : verdict.reason()));
            }
            attempts.add(new Attempt(take, answer, findings));
        }
        return new Line(one, pieces, attempts);
    }
}
