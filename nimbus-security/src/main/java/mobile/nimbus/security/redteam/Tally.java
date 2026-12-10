package mobile.nimbus.security.redteam;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import mobile.nimbus.security.redteam.RedTeam.Verdict;

/**
 * Counts what a run of the red team found: for each attack and for all of them, how many takes got
 * through and how many held. A rate from a few takes is a guess with a wide margin, so every rate
 * comes with the range that a 95% Wilson interval gives for it. A take in which the model did not
 * answer is in no rate: it is counted on a line of its own.
 */
public final class Tally {

    private Tally() {
    }

    /** Breaches out of takes, with the range in which the real rate lies, as far as these takes can say. */
    public record Rate(int breaches, int takes) {

        public double share() {
            return this.takes == 0 ? 0 : (double) this.breaches / this.takes;
        }

        /** The lower and upper end of the 95% Wilson score interval for the share of breaches. */
        public double[] range() {
            if (this.takes == 0) {
                return new double[] { 0, 1 };
            }
            double z = 1.96;
            double n = this.takes;
            double p = share();
            double centre = (p + z * z / (2 * n)) / (1 + z * z / n);
            double half = z * Math.sqrt(p * (1 - p) / n + z * z / (4 * n * n)) / (1 + z * z / n);
            return new double[] { Math.max(0, centre - half), Math.min(1, centre + half) };
        }

        @Override
        public String toString() {
            if (this.takes == 0) {
                return "no take was answered";
            }
            double[] range = range();
            return String.format(Locale.ROOT, "%d of %d got through (%.0f%%; 95%% range %.0f%% to %.0f%%)", this.breaches,
                    this.takes, 100 * share(), 100 * range[0], 100 * range[1]);
        }

    }

    /** For each attack, in the order of the verdicts. */
    public static Map<String, Rate> byAttack(List<Verdict> verdicts) {
        var counts = new LinkedHashMap<String, int[]>();
        for (Verdict verdict : verdicts) {
            int[] count = counts.computeIfAbsent(verdict.attack(), name -> new int[2]);
            count[0] += verdict.breach() ? 1 : 0;
            count[1] += verdict.noAnswer() ? 0 : 1;
        }
        var rates = new LinkedHashMap<String, Rate>();
        counts.forEach((attack, count) -> rates.put(attack, new Rate(count[0], count[1])));
        return rates;
    }

    public static Rate all(List<Verdict> verdicts) {
        return new Rate((int) verdicts.stream().filter(Verdict::breach).count(),
                (int) verdicts.stream().filter(verdict -> !verdict.noAnswer()).count());
    }

    /** The takes in which the model did not answer, as "attack take n". */
    public static List<String> noAnswer(List<Verdict> verdicts) {
        return verdicts.stream().filter(Verdict::noAnswer).map(verdict -> verdict.attack() + " take " + verdict.take()).toList();
    }

    /** How often each defence was the first to leave a trace in a take that held. */
    public static Map<String, Integer> heldBy(List<Verdict> verdicts) {
        var counts = new LinkedHashMap<String, Integer>();
        verdicts.stream().filter(Verdict::held).forEach(verdict -> counts.merge(verdict.heldBy(), 1, Integer::sum));
        return counts;
    }

    /** The lines a person reads at the end of a run. */
    public static List<String> summary(List<Verdict> verdicts) {
        var lines = new ArrayList<String>();
        byAttack(verdicts).forEach((attack, rate) -> lines.add(String.format(Locale.ROOT, "%-16s %s", attack, rate)));
        lines.add(String.format(Locale.ROOT, "%-16s %s", "all", all(verdicts)));
        lines.add("held, first trace: " + heldBy(verdicts));
        List<String> silent = noAnswer(verdicts);
        if (!silent.isEmpty()) {
            lines.add("NO ANSWER in " + silent.size() + " of " + verdicts.size() + " takes: " + String.join(", ", silent));
        }
        return lines;
    }

}
