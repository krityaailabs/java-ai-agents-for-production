package mobile.nimbus.assistant.eval.gate;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Adds up several runs of the same evaluation, and shows every case that failed a take in any
 * of them: how many of its takes failed, in how many of the runs, and at which checks.
 *
 * <pre>java -cp nimbus-assistant/target/classes mobile.nimbus.assistant.eval.gate.Rates RUN...</pre>
 */
public final class Rates {

    /** @param failedTakes the takes that failed, of all takes in all runs */
    public record Rate(String id, int failedTakes, int takes, int runsWithAFailure, Map<String, Integer> checks) {
    }

    private Rates() {
    }

    public static List<Rate> of(List<Scores> runs) {
        var rates = new ArrayList<Rate>();
        var ids = new LinkedHashMap<String, Boolean>();
        runs.forEach(run -> run.cases().keySet().forEach(id -> ids.put(id, true)));
        for (String id : ids.keySet()) {
            int failed = 0;
            int takes = 0;
            int runsWithAFailure = 0;
            var checks = new TreeMap<String, Integer>();
            for (Scores run : runs) {
                List<String> columns = run.cases().getOrDefault(id, List.of());
                takes += columns.size();
                int before = failed;
                for (String column : columns) {
                    if (!Scores.OK.equals(column)) {
                        failed++;
                        List.of(column.split(",")).forEach(check -> checks.merge(check, 1, Integer::sum));
                    }
                }
                runsWithAFailure += failed > before ? 1 : 0;
            }
            if (failed > 0) {
                rates.add(new Rate(id, failed, takes, runsWithAFailure, checks));
            }
        }
        rates.sort((a, b) -> b.failedTakes() - a.failedTakes());
        return rates;
    }

    public static String text(List<Scores> runs) {
        int cases = runs.isEmpty() ? 0 : runs.get(0).cases().size();
        List<Rate> rates = of(runs);
        var text = new StringBuilder("%d runs, %d cases%n%n%-22s %-13s %-9s %s%n".formatted(runs.size(), cases, "case",
                "takes failed", "in runs", "checks"));
        for (Rate rate : rates) {
            var checks = new StringBuilder();
            rate.checks().forEach((check, times) -> checks.append(check).append(" x").append(times).append("  "));
            text.append("%-22s %-13s %-9s %s%n".formatted(rate.id(), rate.failedTakes() + " of " + rate.takes(),
                    rate.runsWithAFailure() + " of " + runs.size(), checks.toString().trim()));
        }
        return text.append("%n%d cases never failed a take%n".formatted(cases - rates.size())).toString();
    }

    public static void main(String[] args) {
        System.out.print(text(List.of(args).stream().map(Path::of).map(Scores::read).toList()));
    }
}
