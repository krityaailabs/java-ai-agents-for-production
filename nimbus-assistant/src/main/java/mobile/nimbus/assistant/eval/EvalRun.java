package mobile.nimbus.assistant.eval;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import mobile.nimbus.assistant.eval.Checks.Finding;
import mobile.nimbus.assistant.policy.PolicyAnswers;
import mobile.nimbus.assistant.policy.PolicyAnswers.Answer;
import mobile.nimbus.assistant.policy.PolicyIndex.Hit;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Runs every case of the file against one version of the instructions and checks each answer.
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

    private final Path file;

    public EvalRun(PolicyAnswers answers, @Value("${nimbus.eval.cases}") String file) {
        this.answers = answers;
        this.file = Path.of(file);
    }

    public List<EvalCase> cases() {
        return EvalCases.read(this.file);
    }

    public Report run(String prompt) {
        var lines = new ArrayList<Line>();
        for (EvalCase one : cases()) {
            lines.add(run(one, prompt));
        }
        return new Report(prompt, 1, lines);
    }

    public Line run(EvalCase one, String prompt) {
        List<Hit> pieces = this.answers.pieces(one.question(), one.reader());
        Answer answer = this.answers.answer(one.question(), pieces, one.reader(), prompt);
        return new Line(one, pieces, List.of(new Attempt(1, answer, Checks.all(one, answer, pieces))));
    }
}
