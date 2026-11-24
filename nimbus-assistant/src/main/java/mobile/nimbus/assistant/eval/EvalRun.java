package mobile.nimbus.assistant.eval;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import mobile.nimbus.assistant.eval.Checks.Finding;
import mobile.nimbus.assistant.policy.PolicyAnswers;
import mobile.nimbus.assistant.policy.PolicyAnswers.Answer;
import mobile.nimbus.assistant.policy.PolicyIndex.Hit;
import mobile.nimbus.assistant.replay.ReplayServer;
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

    public record Report(String prompt, int takes, List<Line> lines) {

        public long passed() {
            return this.lines.stream().filter(Line::passed).count();
        }

        public Line line(String id) {
            return this.lines.stream().filter(line -> line.one().id().equals(id)).findFirst().orElseThrow();
        }
    }

    private final PolicyAnswers answers;

    private final ReplayServer replay;

    private final Path file;

    public EvalRun(PolicyAnswers answers, ReplayServer replay, @Value("${nimbus.eval.cases}") String file) {
        this.answers = answers;
        this.replay = replay;
        this.file = Path.of(file);
    }

    public List<EvalCase> cases() {
        return EvalCases.read(this.file);
    }

    public Report run(String prompt, int takes) {
        var lines = new ArrayList<Line>();
        for (EvalCase one : cases()) {
            lines.add(run(one, prompt, takes));
        }
        return new Report(prompt, takes, lines);
    }

    public Line run(EvalCase one, String prompt, int takes) {
        List<Hit> pieces = this.answers.pieces(one.question(), one.reader());
        var attempts = new ArrayList<Attempt>();
        for (int take = 1; take <= takes; take++) {
            // In replay, take 2 is the second recorded answer to the same request. With a key,
            // every call is a new answer anyway, and the number only says where to store it.
            Answer answer = this.replay.withTake(take, false,
                    () -> this.answers.answer(one.question(), pieces, one.reader(), prompt));
            attempts.add(new Attempt(take, answer, Checks.all(one, answer, pieces)));
        }
        return new Line(one, pieces, attempts);
    }
}
