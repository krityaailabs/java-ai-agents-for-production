package mobile.nimbus.assistant.eval;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import mobile.nimbus.assistant.eval.Judge.Verdict;
import mobile.nimbus.assistant.policy.PolicyAnswers;
import mobile.nimbus.assistant.policy.Reader;
import mobile.nimbus.assistant.replay.ReplayServer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Measures a judge against answers that a person has labelled. The judge is given each answer
 * and the pieces for its question, and its verdict is compared with the person's.
 */
@Service
public class JudgeCalibration {

    /**
     * An answer with a person's verdict.
     *
     * @param supported the person's verdict: is everything the answer says supported by the pieces?
     * @param why the person's reason, for the next person
     * @param origin "recorded" for an answer the assistant gave, "written" for one written by hand to be wrong or hard
     */
    public record Label(String id, Reader reader, String question, String answer, boolean supported, String why,
            String origin) {
    }

    public record Line(Label label, Verdict verdict) {

        public boolean agrees() {
            return this.label.supported() == this.verdict.supported();
        }
    }

    public record Result(String judge, List<Line> lines) {

        public long agreed() {
            return this.lines.stream().filter(Line::agrees).count();
        }

        /** The judge passed an answer that the person failed. These are the mistakes that let a bad answer through. */
        public List<Line> wronglyPassed() {
            return this.lines.stream().filter(line -> line.verdict().supported() && !line.label().supported()).toList();
        }

        /** The judge failed an answer that the person passed. These make people stop reading the report. */
        public List<Line> wronglyFailed() {
            return this.lines.stream().filter(line -> !line.verdict().supported() && line.label().supported()).toList();
        }
    }

    private final Judge judge;

    private final PolicyAnswers answers;

    private final ReplayServer replay;

    private final Path file;

    public JudgeCalibration(Judge judge, PolicyAnswers answers, ObjectProvider<ReplayServer> replay,
            @Value("${nimbus.eval.labels}") String file) {
        this.judge = judge;
        this.answers = answers;
        this.replay = replay.getIfAvailable();
        this.file = Path.of(file);
    }

    public List<Label> labels() {
        return JsonMapper.builder().build().readValue(this.file.toFile(), new TypeReference<List<Label>>() {
        });
    }

    /** @param take which of the judge's recorded verdicts to use; a judge does not have to say the same thing twice */
    public Result run(String judge, int take) {
        var lines = new ArrayList<Line>();
        for (Label label : labels()) {
            var pieces = this.answers.pieces(label.question(), label.reader());
            Supplier<Judge.Verdict> ask = () -> this.judge.verdict(judge, label.question(), label.reader(), pieces,
                    label.answer());
            lines.add(new Line(label, this.replay == null ? ask.get() : this.replay.withTake(take, false, ask)));
        }
        return new Result(judge, lines);
    }
}
