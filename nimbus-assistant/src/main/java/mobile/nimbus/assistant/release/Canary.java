package mobile.nimbus.assistant.release;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Compares the pods of a canary with the stable pods on what customers of the policy channel got,
 * and says whether the canary may stay. It reads the counters that the pods publish, as the text
 * of /actuator/prometheus, all pods of one track in one file, and asks nobody anything:
 *
 * <pre>java -cp nimbus-assistant/target/classes mobile.nimbus.assistant.release.Canary STABLE CANARY</pre>
 *
 * Exit status: 0 the canary may be promoted, 1 roll it back, 2 no verdict (the stable pods are
 * failing themselves, or the files cannot be read), 3 too few answers yet to say.
 */
public final class Canary {

    /**
     * Below this many requests to either track, nothing is decided. And below this many answers
     * from either track, the canary is not promoted: "sent away" is a share of the answers, and
     * when most requests fail on both tracks (the provider is down, say) there are hardly any.
     */
    public static final int ENOUGH = 30;

    /**
     * How far a difference has to be from what chance makes, in standard errors, before it counts.
     * 1.645 is the one-sided 5% point of the normal distribution: a canary that is no worse than
     * the stable pods is rolled back by mistake about one time in twenty, for each of the two signals.
     */
    public static final double LIMIT = 1.645;

    /**
     * When the stable pods fail more than this share of their requests, there is no verdict. The
     * stable track is what the canary is measured against: while it is failing itself, "no worse
     * than stable" says nothing, and promoting on it would release into an incident. The 5% is chosen,
     * not derived: set it from what your own service fails on an ordinary day.
     */
    public static final double STABLE_MAY_FAIL = 0.05;

    /** What one track's pods counted, added up. */
    public record Counts(long requests, long errors, long answers, long sentAway) {

        /** What was counted since these earlier counts of the same pods. */
        Counts since(Counts earlier) {
            var counts = new Counts(this.requests - earlier.requests, this.errors - earlier.errors, this.answers - earlier.answers,
                    this.sentAway - earlier.sentAway);
            if (counts.requests < 0 || counts.errors < 0 || counts.answers < 0 || counts.sentAway < 0) {
                throw new IllegalArgumentException("a stable pod was started again since the snapshot, so its counters began "
                        + "at zero; take a new snapshot");
            }
            return counts;
        }

        double errorShare() {
            return this.requests == 0 ? 0 : (double) this.errors / this.requests;
        }

        double sentAwayShare() {
            return this.answers == 0 ? 0 : (double) this.sentAway / this.answers;
        }
    }

    public enum Verdict {
        PROMOTE(0), ROLL_BACK(1), NO_VERDICT(2), WAIT(3);

        private final int status;

        Verdict(int status) {
            this.status = status;
        }

        public int status() {
            return this.status;
        }
    }

    public record Signal(String name, double stable, double canary, double z, boolean worse) {
    }

    public record Result(Counts stable, Counts canary, Signal errors, Signal sentAway, Verdict verdict) {
    }

    private static final Pattern LINE = Pattern.compile("^([a-zA-Z_:][a-zA-Z0-9_:]*)\\{([^}]*)\\}\\s+(\\S+)");

    private static final Pattern LABEL = Pattern.compile("(\\w+)=\"([^\"]*)\"");

    private static final String PATH = "/policy/ask";

    /** The counts of the policy channel in the text of one or more pods' /actuator/prometheus. */
    public static Counts counts(String prometheus) {
        long requests = 0;
        long errors = 0;
        long answers = 0;
        long sentAway = 0;
        for (String line : prometheus.split("\n")) {
            Matcher m = LINE.matcher(line.strip());
            if (!m.find()) {
                continue;
            }
            Map<String, String> labels = labels(m.group(2));
            long value = Math.round(Double.parseDouble(m.group(3)));
            if ("http_server_requests_seconds_count".equals(m.group(1)) && PATH.equals(labels.get("uri"))) {
                requests += value;
                if (labels.getOrDefault("status", "").startsWith("5")) {
                    errors += value;
                }
            }
            else if ("nimbus_policy_answers_total".equals(m.group(1)) && PATH.equals(labels.get("path"))) {
                answers += value;
                if ("false".equals(labels.get("found"))) {
                    sentAway += value;
                }
            }
        }
        return new Counts(requests, errors, answers, sentAway);
    }

    private static Map<String, String> labels(String text) {
        var labels = new LinkedHashMap<String, String>();
        Matcher m = LABEL.matcher(text);
        while (m.find()) {
            labels.put(m.group(1), m.group(2));
        }
        return labels;
    }

    /**
     * How many standard errors the canary's share is above the stable pods' share: the test for two
     * proportions, with the shares pooled. 0 when neither track has a single case.
     */
    static double z(long canaryHits, long canaryAll, long stableHits, long stableAll) {
        if (canaryAll == 0 || stableAll == 0) {
            return 0;
        }
        double pooled = (double) (canaryHits + stableHits) / (canaryAll + stableAll);
        double error = Math.sqrt(pooled * (1 - pooled) * (1.0 / canaryAll + 1.0 / stableAll));
        if (error == 0) {
            return 0;
        }
        return ((double) canaryHits / canaryAll - (double) stableHits / stableAll) / error;
    }

    public static Result judge(Counts stable, Counts canary) {
        double ze = z(canary.errors(), canary.requests(), stable.errors(), stable.requests());
        double zs = z(canary.sentAway(), canary.answers(), stable.sentAway(), stable.answers());
        var errors = new Signal("errors", stable.errorShare(), canary.errorShare(), ze, ze >= LIMIT);
        var sentAway = new Signal("sent away", stable.sentAwayShare(), canary.sentAwayShare(), zs, zs >= LIMIT);
        Verdict verdict = Math.min(canary.requests(), stable.requests()) < ENOUGH ? Verdict.WAIT
                : errors.worse() || sentAway.worse() ? Verdict.ROLL_BACK
                : stable.errorShare() > STABLE_MAY_FAIL ? Verdict.NO_VERDICT
                : Math.min(canary.answers(), stable.answers()) < ENOUGH ? Verdict.WAIT : Verdict.PROMOTE;
        return new Result(stable, canary, errors, sentAway, verdict);
    }

    public static String text(Result result) {
        var text = new StringBuilder();
        text.append("%-10s %9s %7s %8s %10s\n".formatted("track", "requests", "errors", "answers", "sent away"));
        for (var row : new Object[][] { { "stable", result.stable() }, { "canary", result.canary() } }) {
            Counts c = (Counts) row[1];
            text.append("%-10s %9d %7d %8d %10d\n".formatted(row[0], c.requests(), c.errors(), c.answers(), c.sentAway()));
        }
        text.append("\n");
        for (Signal s : new Signal[] { result.errors(), result.sentAway() }) {
            text.append("%-10s stable %5.1f%%  canary %5.1f%%  z %5.2f  %s\n".formatted(s.name(), 100 * s.stable(),
                    100 * s.canary(), s.z(), s.worse() ? "WORSE" : "not worse"));
        }
        text.append("\nverdict: %s".formatted(result.verdict().name().replace('_', ' ')));
        if (result.verdict() == Verdict.WAIT) {
            text.append(" (the canary has %d requests and %d answers, the stable pods %d and %d; %d of each are needed)".formatted(
                    result.canary().requests(), result.canary().answers(), result.stable().requests(),
                    result.stable().answers(), ENOUGH));
        }
        if (result.verdict() == Verdict.NO_VERDICT) {
            text.append(" (the stable pods fail %.1f%% of their requests, more than %.0f%%: that comes first, then judge again)".formatted(
                    100 * result.stable().errorShare(), 100 * STABLE_MAY_FAIL));
        }
        return text.append("\n").toString();
    }

    public static void main(String[] args) {
        if (args.length != 2 && args.length != 3) {
            System.err.println("usage: Canary STABLE CANARY [STABLE-BEFORE] (each the /actuator/prometheus text of one track's pods; "
                    + "STABLE-BEFORE is the stable pods' text from when the canary was started)");
            System.exit(2);
        }
        try {
            Counts stable = counts(Files.readString(Path.of(args[0])));
            if (args.length == 3) {
                // The canary's pods began at zero when they were started. The stable pods have counted for longer.
                stable = stable.since(counts(Files.readString(Path.of(args[2]))));
            }
            Result result = judge(stable, counts(Files.readString(Path.of(args[1]))));
            System.out.print(text(result));
            System.exit(result.verdict().status());
        }
        catch (IOException | UncheckedIOException | IllegalArgumentException ex) {
            System.err.println("cannot read the counts: " + ex.getMessage());
            System.exit(2);
        }
    }
}
