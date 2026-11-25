package mobile.nimbus.assistant.eval;

import java.util.List;

import mobile.nimbus.assistant.eval.Checks.Finding;
import mobile.nimbus.assistant.eval.EvalRun.Attempt;
import mobile.nimbus.assistant.eval.EvalRun.Line;
import mobile.nimbus.assistant.eval.EvalRun.Report;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** The evaluation, for a person at a terminal. The same runs are JUnit tests. */
@RestController
public class EvalController {

    private static final String TEXT = "text/plain;charset=UTF-8";

    private final EvalRun run;

    private final JudgeCalibration calibration;

    public EvalController(EvalRun run, JudgeCalibration calibration) {
        this.run = run;
        this.calibration = calibration;
    }

    /**
     * Runs every case against one version of the instructions.
     *
     * @param show "all" for every case, "failed" for the cases with a failed check only
     * @param judge a version of the judge, to have every answer judged as well
     * @param set "main" for the cases we work with, "held-back" for the ones that are run once
     */
    @GetMapping(path = "/internal/eval/run", produces = TEXT)
    public String run(@RequestParam(defaultValue = "v1") String prompt, @RequestParam(defaultValue = "1") int takes,
            @RequestParam(defaultValue = "failed") String show, @RequestParam(defaultValue = "") String judge,
            @RequestParam(defaultValue = "main") String set) {
        var cases = "held-back".equals(set) ? this.run.heldBack() : this.run.cases();
        return text(this.run.run(prompt, takes, judge, cases), "all".equals(show));
    }

    /**
     * The same run as lines that a program can compare: one line for a case, one column for a
     * take. After the lines, as comments, what every failed check found.
     */
    @GetMapping(path = "/internal/eval/scores", produces = TEXT)
    public String scores(@RequestParam(defaultValue = "v1") String prompt, @RequestParam(defaultValue = "3") int takes,
            @RequestParam(defaultValue = "") String judge) {
        Report report = this.run.run(prompt, takes, judge, this.run.cases());
        var text = new StringBuilder(report.scores().text());
        for (Line line : report.lines()) {
            for (Attempt attempt : line.attempts()) {
                for (Finding finding : attempt.findings()) {
                    if (!finding.passed()) {
                        text.append("# %s take %d, %s: %s | answer: %s%n".formatted(line.one().id(), attempt.take(),
                                finding.check(), finding.detail(), attempt.answer().answer().replaceAll("\\s+", " ")));
                    }
                }
            }
        }
        return text.toString();
    }

    /** One case, with the answer in full. */
    @GetMapping(path = "/internal/eval/case", produces = TEXT)
    public String one(@RequestParam String id, @RequestParam(defaultValue = "v1") String prompt,
            @RequestParam(defaultValue = "1") int takes, @RequestParam(defaultValue = "") String judge) {
        EvalCase one = this.run.cases().stream().filter(c -> c.id().equals(id)).findFirst()
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "no case called " + id));
        Line line = this.run.run(one, prompt, takes, judge);
        var text = new StringBuilder("%s, %s: %s%n".formatted(one.id(), one.reader().name().toLowerCase(), one.question()));
        for (Attempt attempt : line.attempts()) {
            text.append("%ntake %d: %s%n  %s%n".formatted(attempt.take(), attempt.passed() ? "pass" : "FAIL",
                    attempt.answer().answer()));
            for (Finding finding : attempt.findings()) {
                if (!finding.passed()) {
                    text.append("  %s: %s%n".formatted(finding.check(), finding.detail()));
                }
            }
        }
        return text.toString();
    }

    /**
     * Runs the cases against two versions of the instructions and shows only the cases that
     * came out differently, or failed with both.
     */
    @GetMapping(path = "/internal/eval/compare", produces = TEXT)
    public String compare(@RequestParam String from, @RequestParam String to, @RequestParam(defaultValue = "1") int takes,
            @RequestParam(defaultValue = "") String judge) {
        Report before = this.run.run(from, takes, judge, this.run.cases());
        Report after = this.run.run(to, takes, judge, this.run.cases());
        int same = 0;
        int broken = 0;
        int fixed = 0;
        int neither = 0;
        var text = new StringBuilder();
        for (Line was : before.lines()) {
            Line is = after.line(was.one().id());
            if (was.passed() && is.passed()) {
                same++;
                continue;
            }
            String kind;
            if (was.passed()) {
                kind = "BROKEN";
                broken++;
            }
            else if (is.passed()) {
                kind = "fixed";
                fixed++;
            }
            else {
                kind = "neither";
                neither++;
            }
            text.append("%-8s %-20s %s: %-18s %s: %s%n".formatted(kind, was.one().id(), from, failed(was, before.checks()), to,
                    failed(is, after.checks())));
        }
        String either = either(before).isEmpty() ? "" : from + ": " + either(before) + to + ": " + either(after);
        return "%s -> %s, %d cases, %d %s each%s%n%n%s%npass with both: %d   BROKEN by %s: %d   fixed by %s: %d   pass with neither: %d%n%s"
            .formatted(from, to, before.lines().size(), takes, takes == 1 ? "take" : "takes",
                    judge.isEmpty() ? "" : ", judge " + judge, text, same, to, broken, to, fixed, neither, either);
    }

    /**
     * What a count of passes cannot show: where either is right, "not found" passes and so does
     * a useful answer. This line says how often the reader got the second.
     */
    private static String either(Report report) {
        List<Attempt> attempts = report.lines()
            .stream()
            .filter(line -> line.one().expect() == EvalCase.Expect.EITHER)
            .flatMap(line -> line.attempts().stream())
            .toList();
        long answered = attempts.stream().filter(attempt -> attempt.answer().found() && attempt.passed()).count();
        return attempts.isEmpty() ? "" : "where either is right: %d of %d answers gave a near rule and passed; the others said \"not found\" or failed%n"
            .formatted(answered, attempts.size());
    }

    /** The checks that failed in at least one attempt at a case, or "pass". */
    private static String failed(Line line, List<String> checks) {
        List<String> names = checks.stream()
            .filter(name -> line.attempts().stream().anyMatch(attempt -> !attempt.passed(name)))
            .toList();
        return names.isEmpty() ? "pass" : String.join(",", names);
    }

    /** Measures a judge against the answers that a person has labelled. */
    @GetMapping(path = "/internal/eval/judge", produces = TEXT)
    public String judge(@RequestParam String judge, @RequestParam(defaultValue = "1") int take) {
        JudgeCalibration.Result result = this.calibration.run(judge, take);
        long bad = result.lines().stream().filter(line -> !line.label().supported()).count();
        var text = new StringBuilder("judge %s against %d labelled answers: agrees on %d%n".formatted(result.judge(),
                result.lines().size(), result.agreed()));
        text.append("  of %d answers the person failed, the judge passed %d%n".formatted(bad, result.wronglyPassed().size()));
        text.append("  of %d answers the person passed, the judge failed %d%n".formatted(result.lines().size() - bad,
                result.wronglyFailed().size()));
        for (JudgeCalibration.Line line : result.wronglyPassed()) {
            text.append("%nwrongly passed: %s%n  answer: %s%n  person: %s%n  judge:  %s%n".formatted(line.label().id(),
                    line.label().answer(), line.label().why(), line.verdict().reason()));
        }
        for (JudgeCalibration.Line line : result.wronglyFailed()) {
            text.append("%nwrongly failed: %s%n  answer: %s%n  person: %s%n  judge:  %s%n".formatted(line.label().id(),
                    line.label().answer(), line.label().why(), line.verdict().reason()));
        }
        return text.toString();
    }

    static String text(Report report, boolean all) {
        var text = new StringBuilder("%-22s".formatted("case"));
        report.checks().forEach(name -> text.append("%-10s".formatted(name)));
        text.append(report.takes() > 1 ? "passes\n" : "\n");
        var details = new StringBuilder();
        for (Line line : report.lines()) {
            if (all || !line.passed()) {
                text.append("%-22s".formatted(line.one().id()));
                for (String name : report.checks()) {
                    long failed = line.attempts().stream().filter(attempt -> !attempt.passed(name)).count();
                    text.append("%-10s".formatted(failed == 0 ? "ok" : report.takes() > 1 ? "FAIL x" + failed : "FAIL"));
                }
                text.append(report.takes() > 1 ? "%d of %d%n".formatted(line.passes(), report.takes()) : "\n");
            }
            for (Attempt attempt : line.attempts()) {
                for (Finding finding : attempt.findings()) {
                    if (!finding.passed()) {
                        details.append("%s%s, %s: %s%n".formatted(line.one().id(),
                                report.takes() > 1 ? " take " + attempt.take() : "", finding.check(), finding.detail()));
                    }
                }
            }
        }
        text.append("%ninstructions %s%s, %d cases, %d %s each: %d passed, %d failed%n".formatted(report.prompt(),
                report.judge().isEmpty() ? "" : " with judge " + report.judge(), report.lines().size(), report.takes(),
                report.takes() == 1 ? "take" : "takes", report.passed(), report.lines().size() - report.passed()));
        text.append(either(report));
        return text.append(details.isEmpty() ? "" : "\n" + details).toString();
    }
}
