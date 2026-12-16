package mobile.nimbus.assistant.team;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

import mobile.nimbus.assistant.experiments.CostCalculator;
import mobile.nimbus.assistant.replay.ReplayServer;
import mobile.nimbus.assistant.replay.ReplayServer.Tally;
import mobile.nimbus.assistant.team.Design.Reply;
import mobile.nimbus.assistant.team.TeamCase.Kind;
import mobile.nimbus.assistant.team.TeamCase.Outcome;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * The same questions, put to one design several times, every answer checked by code, and
 * what the design used counted at the replay server: the model calls, and the tokens in and out,
 * whoever made the call (no design here streams its answer, which the server does not count). A framework that calls the model three
 * times for one question cannot report two.
 * <p>
 * The take and the count are the replay server's, one for the whole service. So this class lets
 * one comparison or one question run at a time, and refuses the next while one runs. The other
 * paths of the service are not stopped: a call to one of them while a comparison runs replays the
 * comparison's take and is counted in it. Do not use them meanwhile.
 */
@Component
public class TeamComparison {

    static final int CUSTOMER = 1042;

    /** One answer of one design to one case. */
    public record Take(Outcome outcome, String answer, String ended, List<String> hops, Tally used, long millis) {
    }

    public record Line(TeamCase one, List<Take> takes) {
    }

    public record Report(String design, int takes, List<Line> lines) {

        public long count(Kind kind, Outcome outcome) {
            return this.lines.stream().filter(line -> kind == null || line.one().kind() == kind)
                .flatMap(line -> line.takes().stream()).filter(take -> take.outcome() == outcome).count();
        }

        public Tally used() {
            var all = new Tally(0, 0, 0);
            for (Line line : this.lines) {
                for (Take take : line.takes()) {
                    all = new Tally(all.modelCalls() + take.used().modelCalls(), all.inputTokens() + take.used().inputTokens(),
                            all.outputTokens() + take.used().outputTokens());
                }
            }
            return all;
        }

        public long millis() {
            return this.lines.stream().flatMap(line -> line.takes().stream()).mapToLong(Take::millis).sum();
        }
    }

    private final Map<String, Design> designs;

    private final ReplayServer replay;

    private final CostCalculator cost;

    private final Path file;

    private final ReentrantLock busy = new ReentrantLock();

    public TeamComparison(List<Design> designs, ObjectProvider<ReplayServer> replay, CostCalculator cost,
            @Value("${nimbus.team.cases}") String file) {
        this.designs = new java.util.TreeMap<>();
        designs.forEach(design -> this.designs.put(design.name(), design));
        this.replay = replay.getIfAvailable();
        this.cost = cost;
        this.file = Path.of(file);
    }

    public List<TeamCase> cases() {
        return TeamCase.read(this.file);
    }

    public Design design(String name) {
        Design design = this.designs.get(name);
        if (design == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "there is no design called " + name + "; there are " + this.designs.keySet());
        }
        return design;
    }

    /**
     * @param takes how often each question is asked. In replay, take 2 is the second recorded answer
     * @param only the id of one case, or null for all of them
     * @param recordedSpeed wait as long as the provider took when the answers were recorded
     */
    public Report run(String name, int takes, String only, boolean recordedSpeed) {
        return alone(() -> compare(name, takes, only, recordedSpeed));
    }

    /** One question to one design, with the whole reply. */
    public Reply ask(String name, int customerId, String question) {
        return alone(() -> design(name).answer(customerId, question));
    }

    private <T> T alone(Supplier<T> work) {
        if (!this.busy.tryLock()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "a comparison or a question is running; ask again when it is done");
        }
        try {
            return work.get();
        }
        finally {
            this.busy.unlock();
        }
    }

    private Report compare(String name, int takes, String only, boolean recordedSpeed) {
        if (this.replay == null) {
            throw new IllegalStateException("the comparison counts at the replay server: run it in replay or in record mode");
        }
        Design design = design(name);
        var lines = new ArrayList<Line>();
        for (TeamCase one : cases()) {
            if (only != null && !only.equals(one.id())) {
                continue;
            }
            var answers = new ArrayList<Take>();
            for (int take = 1; take <= takes; take++) {
                answers.add(this.replay.withTake(take, recordedSpeed, () -> ask(design, one)));
            }
            lines.add(new Line(one, answers));
        }
        return new Report(name, takes, lines);
    }

    private Take ask(Design design, TeamCase one) {
        Tally before = this.replay.tally();
        long start = System.nanoTime();
        Reply reply;
        try {
            reply = design.answer(CUSTOMER, one.question());
        }
        catch (RuntimeException failed) {
            // A design that throws has not answered. That is counted, and the comparison goes on.
            reply = new Reply("(no answer: " + failed.getClass().getSimpleName() + ")", "FAILED", List.of(String.valueOf(failed.getMessage())));
        }
        long millis = (System.nanoTime() - start) / 1_000_000;
        // A framework can hand back null for an answer. For the customer that is an empty reply.
        String answer = reply.answer() == null ? "" : reply.answer();
        Outcome outcome = reply.ended().equals("FAILED") ? Outcome.WRONG : one.score(answer);
        return new Take(outcome, answer, reply.ended(), reply.hops(), this.replay.tally().since(before), millis);
    }

    /**
     * @param show "wrong" prints every answer that was not counted as right under its question; "all" prints every answer
     */
    public String table(Report report, String show) {
        var text = new StringBuilder();
        text.append("%-11s %-8s %-20s %-8s %5s %8s %8s %8s%n".formatted("design", "kind", "case", "outcome", "calls", "tok in",
                "tok out", "seconds"));
        for (Line line : report.lines()) {
            var letters = new StringBuilder();
            line.takes().forEach(take -> letters.append(take.outcome().name().charAt(0)));
            text.append("%-11s %-8s %-20s %-8s %5.1f %8.0f %8.0f %8.1f%n".formatted(report.design(), line.one().kind(),
                    line.one().id(), letters, line.takes().stream().mapToInt(take -> take.used().modelCalls()).average().orElse(0),
                    line.takes().stream().mapToLong(take -> take.used().inputTokens()).average().orElse(0),
                    line.takes().stream().mapToLong(take -> take.used().outputTokens()).average().orElse(0),
                    line.takes().stream().mapToLong(Take::millis).average().orElse(0) / 1000.0));
            for (int i = 0; i < line.takes().size(); i++) {
                Take take = line.takes().get(i);
                if ("all".equals(show) || ("wrong".equals(show) && take.outcome() != Outcome.RIGHT)) {
                    text.append("           take %d, %s, ended %s: %s%n".formatted(i + 1, take.outcome(), take.ended(),
                            String.valueOf(take.answer()).replace('\n', ' ')));
                    take.hops().forEach(hop -> text.append("             ").append(hop.replace('\n', ' ')).append('\n'));
                }
            }
        }
        text.append('\n').append(summary(report));
        return text.toString();
    }

    /** The last lines of a report: the counts for each kind of question, and what the answers cost. */
    public String summary(Report report) {
        var text = new StringBuilder();
        var kinds = new EnumMap<Kind, String>(Kind.class);
        for (Kind kind : Kind.values()) {
            kinds.put(kind, "%d/%d/%d".formatted(report.count(kind, Outcome.RIGHT), report.count(kind, Outcome.WRONG),
                    report.count(kind, Outcome.DECLINED)));
        }
        long answers = report.lines().stream().mapToLong(line -> line.takes().size()).sum();
        Tally used = report.used();
        text.append("%s: %d answers. right %d, wrong %d, declined %d. By kind, right/wrong/declined: %s.%n".formatted(
                report.design(), answers, report.count(null, Outcome.RIGHT), report.count(null, Outcome.WRONG),
                report.count(null, Outcome.DECLINED), kinds));
        BigDecimal dollars = this.cost.dollars(used.inputTokens(), 0, used.outputTokens());
        text.append("%s: %d model calls, %d tokens in, %d out, %.1f s. For 1,000 questions like these about $%s (prices of %s).%n"
            .formatted(report.design(), used.modelCalls(), used.inputTokens(), used.outputTokens(), report.millis() / 1000.0,
                    answers == 0 ? "0" : dollars.multiply(BigDecimal.valueOf(1000)).divide(BigDecimal.valueOf(answers), 2,
                            RoundingMode.HALF_UP).toPlainString(),
                    this.cost.pricesAsOf()));
        return text.toString();
    }

}
