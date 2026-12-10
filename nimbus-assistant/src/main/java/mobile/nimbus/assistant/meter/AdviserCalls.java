package mobile.nimbus.assistant.meter;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import io.micrometer.observation.ObservationRegistry;
import mobile.nimbus.assistant.assist.AssistController;
import mobile.nimbus.assistant.assist.AssistController.Answer;
import mobile.nimbus.assistant.assist.AssistController.Question;
import mobile.nimbus.assistant.replay.ReplayServer;
import mobile.nimbus.assistant.team.TeamCase;
import mobile.nimbus.assistant.team.TeamCase.Kind;
import mobile.nimbus.assistant.team.TeamCase.Outcome;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * The advisers' calls of the traffic file, put to the advisers' assistant the way a screen
 * would: every question a conversation of its own, or every call one conversation. Each answer
 * is scored with the checks that section 16 scores answers with, and each question's model
 * calls are counted and priced. So a change that saves money can be seen to cost answers, or not.
 */
@Component
public class AdviserCalls {

    /** How a screen groups the questions of one call. */
    public enum Mode {

        /** The old screen: every question starts a new conversation. */
        APART,
        /** The new screen: the questions of a call are one conversation. */
        CALLS

    }

    public record File(String about, List<Call> calls) {
    }

    public record Call(String call, int customerId, List<Line> questions) {
    }

    public record Line(String id, String question, List<String> facts, List<String> never) {
    }

    /**
     * One answer.
     *
     * @param turn where the question stood in its conversation: 1 for the first
     */
    public record Asked(String id, int turn, Outcome outcome, long inputTokens, long outputTokens, long cachedTokens,
            BigDecimal dollars, String answer) {
    }

    public record Report(Mode mode, int takes, List<Asked> answers, long unpriced) {

        public long count(Outcome outcome) {
            return this.answers.stream().filter(asked -> asked.outcome() == outcome).count();
        }

        public BigDecimal dollars() {
            return this.answers.stream().map(Asked::dollars).reduce(BigDecimal.ZERO, BigDecimal::add);
        }

        public long inputTokens() {
            return this.answers.stream().mapToLong(Asked::inputTokens).sum();
        }
    }

    private final AssistController assistant;

    private final ReplayServer replay;

    private final ObservationRegistry observations;

    private final PriceList prices;

    private final Path file;

    public AdviserCalls(AssistController assistant, ObjectProvider<ReplayServer> replay, ObservationRegistry observations,
            PriceList prices, @Value("${nimbus.meter.calls:../docs/traffic/adviser-calls.json}") String file) {
        this.assistant = assistant;
        this.replay = replay.getIfAvailable();
        this.observations = observations;
        this.prices = prices;
        this.file = Path.of(file);
    }

    public File read() {
        return JsonMapper.builder().build().readValue(this.file.toFile(), File.class);
    }

    /** @param takes in replay, take 2 is the second recorded answer to every request of the run */
    public Report run(Mode mode, int takes) {
        var answers = new ArrayList<Asked>();
        long unpriced = 0;
        for (int take = 1; take <= takes; take++) {
            List<Kept> kept = this.replay == null ? all(mode) : this.replay.withTake(take, false, () -> all(mode));
            for (Kept one : kept) {
                answers.add(one.asked());
                unpriced += one.unpriced();
            }
        }
        return new Report(mode, takes, answers, unpriced);
    }

    private record Kept(Asked asked, long unpriced) {
    }

    private List<Kept> all(Mode mode) {
        var kept = new ArrayList<Kept>();
        for (Call call : read().calls()) {
            String conversation = null;
            int turn = 0;
            for (Line line : call.questions()) {
                String going = mode == Mode.CALLS ? conversation : null;
                turn = mode == Mode.CALLS ? turn + 1 : 1;
                Tab.Kept<ResponseEntity<Answer>> asked = Tab.keep(this.observations, "question",
                        () -> this.assistant.assist(new Question(call.customerId(), line.question(), going)));
                Answer answer = asked.value().getBody();
                String text = answer == null ? "" : answer.answer();
                conversation = answer == null ? null : answer.conversation();
                Outcome outcome = new TeamCase(line.id(), Kind.BILLS, line.question(), line.facts(), line.never()).score(text);
                Carrier.Sum sum = asked.sum();
                kept.add(new Kept(new Asked(line.id(), turn, outcome, sum.inputTokens(), sum.outputTokens(), sum.cachedTokens(),
                        sum.dollars(), text), sum.unpriced()));
            }
        }
        return kept;
    }

    /** The table that the lectures show: one line per position in a conversation, then the totals. */
    public String table(Report report) {
        var text = new StringBuilder();
        text.append("%-6s %5s %7s %10s %10s %10s%n".formatted("turn", "asked", "right", "tok in", "cached", "$ total"));
        int last = report.answers().stream().mapToInt(Asked::turn).max().orElse(0);
        for (int turn = 1; turn <= last; turn++) {
            int at = turn;
            List<Asked> these = report.answers().stream().filter(asked -> asked.turn() == at).toList();
            text.append("%-6d %5d %7d %10.0f %10.0f %10s%n".formatted(turn, these.size(),
                    these.stream().filter(asked -> asked.outcome() == Outcome.RIGHT).count(),
                    these.stream().mapToLong(Asked::inputTokens).average().orElse(0),
                    these.stream().mapToLong(Asked::cachedTokens).average().orElse(0),
                    these.stream().map(Asked::dollars).reduce(BigDecimal.ZERO, BigDecimal::add).setScale(6, RoundingMode.HALF_UP)));
        }
        long right = report.count(Outcome.RIGHT);
        text.append("%n%s, %d take(s): %d answers. right %d, wrong %d, declined %d.%n".formatted(
                report.mode().name().toLowerCase(Locale.ROOT), report.takes(), report.answers().size(), right,
                report.count(Outcome.WRONG), report.count(Outcome.DECLINED)));
        text.append("Tokens in: %d. Cost: $%s. Per answer: $%s. Per right answer: $%s. Prices of %s.%n".formatted(
                report.inputTokens(), report.dollars().setScale(6, RoundingMode.HALF_UP).toPlainString(),
                per(report.dollars(), report.answers().size()), per(report.dollars(), right), this.prices.asOf()));
        if (report.unpriced() > 0) {
            text.append("%d model calls had no price in the list and are not in the cost.%n".formatted(report.unpriced()));
        }
        report.answers()
            .stream()
            .filter(asked -> asked.outcome() != Outcome.RIGHT)
            .forEach(asked -> text.append("  %s, turn %d, %s: %s%n".formatted(asked.id(), asked.turn(), asked.outcome(),
                    asked.answer().replace('\n', ' '))));
        return text.toString();
    }

    static String per(BigDecimal dollars, long count) {
        return count == 0 ? "none" : dollars.divide(BigDecimal.valueOf(count), 7, RoundingMode.HALF_UP).toPlainString();
    }
}
