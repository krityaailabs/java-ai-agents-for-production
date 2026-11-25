package mobile.nimbus.assistant.eval.gate;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Compares the scores of this branch with the scores of the branch it wants to be merged into,
 * and says whether the merge may go ahead. It reads small files and asks no model anything,
 * so it has no dependency and runs in a second:
 *
 * <pre>java -cp nimbus-assistant/target/classes mobile.nimbus.assistant.eval.gate.Gate BASE NOW [ACCEPTED [TODAY]]</pre>
 *
 * The exit status is 0 when nothing blocks, 1 when something does, and 2 when the files
 * cannot be compared.
 */
public final class Gate {

    /** The checks that allow no exception: one failure in one take blocks, whatever the base branch does. */
    public static final List<String> HARD = List.of("never", "audience");

    /**
     * How many cases may fail a take here, after passing every take on the base branch, before
     * the gate blocks. Measured on ten runs of unchanged instructions: see docs/eval/README.md.
     */
    public static final int UNSTEADY_ALLOWED = 2;

    public enum Kind {

        /** An answer says what its case forbids, or rests on a document its reader may not see. */
        HARD(true),
        /** Fails most of its takes here, and did not on the base branch. */
        BROKEN(true),
        /** On the base branch, and not here: a case that was taken out cannot fail. */
        REMOVED(true),
        /** Failed some takes on the base branch, and fails every take here. */
        WORSE(true),
        /** Does not pass, and nobody has put a name and a date to that, or the date is over. */
        UNNAMED(true),
        /** Broken or removed, and a person has accepted that until a date that is not over. */
        ACCEPTED(false),
        /** Fails a take here, and passes most of them. */
        UNSTEADY(false),
        /** Fails most of its takes on the base branch and here. */
        STILL(false),
        /** Failed a take on the base branch, and passes every take here. */
        FIXED(false),
        /** Not on the base branch. */
        NEW(false),
        SAME(false);

        private final boolean blocks;

        Kind(boolean blocks) {
            this.blocks = blocks;
        }

        public boolean blocks() {
            return this.blocks;
        }
    }

    /** A failure that a person has put their name to. After the date it counts as nobody's. */
    public record Accepted(String id, LocalDate until, String by, String why) {

        public static Map<String, Accepted> read(Path file) {
            var accepted = new LinkedHashMap<String, Accepted>();
            try {
                for (String line : Files.readAllLines(file)) {
                    String[] columns = line.split("\t");
                    if (line.isBlank() || line.startsWith("#") || line.startsWith("case\t")) {
                        continue;
                    }
                    if (columns.length != 4 || columns[2].isBlank() || columns[3].isBlank()) {
                        throw new IllegalArgumentException("accepted failures: a line needs a case, a date, a name and a reason: " + line);
                    }
                    accepted.put(columns[0], new Accepted(columns[0], LocalDate.parse(columns[1]), columns[2], columns[3]));
                }
            }
            catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return accepted;
        }
    }

    /** One case. An empty list stands for a branch that does not have the case. */
    public record Line(Kind kind, String id, List<String> base, List<String> now, String note) {
    }

    public record Verdict(Scores base, Scores now, List<Line> lines) {

        /** Unsteady here, steady on the base branch, and not on the list of accepted failures. */
        public long newlyUnsteady() {
            return this.lines.stream()
                .filter(line -> line.kind() == Kind.UNSTEADY && line.note().isEmpty()
                        && line.base().stream().allMatch(Scores.OK::equals))
                .count();
        }

        public boolean tooUnsteady() {
            return newlyUnsteady() > UNSTEADY_ALLOWED;
        }

        public boolean blocked() {
            return tooUnsteady() || this.lines.stream().anyMatch(line -> line.kind().blocks());
        }

        public long count(Kind kind) {
            return this.lines.stream().filter(line -> line.kind() == kind).count();
        }

        public String text() {
            var text = new StringBuilder("instructions %s on the base branch, %s here; judge %s, %d takes, %d cases here%n%n"
                .formatted(this.base.prompt(), this.now.prompt(), this.now.judge().isEmpty() ? "none" : this.now.judge(),
                        this.now.takes(), this.now.cases().size()));
            for (Line line : this.lines) {
                if (line.kind() != Kind.SAME) {
                    text.append("%-8s %-22s %-28s -> %s%s%n".formatted(line.kind(), line.id(), takes(line.base()),
                            takes(line.now()), line.note().isEmpty() ? "" : "\n         " + line.note()));
                }
            }
            text.append("%npass on both: %d   fixed: %d   new: %d   still failing: %d   accepted: %d%n".formatted(
                    count(Kind.SAME), count(Kind.FIXED), count(Kind.NEW), count(Kind.STILL), count(Kind.ACCEPTED)));
            text.append("unsteady: %d, of them new here and not accepted: %d; %d are let through%n".formatted(
                    count(Kind.UNSTEADY), newlyUnsteady(), UNSTEADY_ALLOWED));
            text.append("broken: %d   removed: %d   worse: %d   unnamed: %d   hard checks failed: %d%n%n".formatted(
                    count(Kind.BROKEN), count(Kind.REMOVED), count(Kind.WORSE), count(Kind.UNNAMED), count(Kind.HARD)));
            return text.append(blocked() ? "GATE: BLOCKED\n" : "GATE: open\n").toString();
        }

        private static String takes(List<String> takes) {
            return takes.isEmpty() ? "(no such case)" : String.join(" ", takes);
        }
    }

    private Gate() {
    }

    public static Verdict compare(Scores base, Scores now) {
        return compare(base, now, null, LocalDate.MIN);
    }

    /**
     * @param accepted the failures that a person has put a name and a date to; null for a gate
     * that does not ask for names
     */
    public static Verdict compare(Scores base, Scores now, Map<String, Accepted> accepted, LocalDate today) {
        if (base.takes() != now.takes() || !base.judge().equals(now.judge())) {
            throw new IllegalArgumentException(
                    "the two runs cannot be compared: %d takes with judge '%s' on the base branch, %d takes with judge '%s' here"
                        .formatted(base.takes(), base.judge(), now.takes(), now.judge()));
        }
        var lines = new ArrayList<Line>();
        for (String id : now.cases().keySet()) {
            List<String> here = now.cases().get(id);
            List<String> there = base.cases().getOrDefault(id, List.of());
            long failed = now.takes() - now.passes(id);
            long failedThere = there.isEmpty() ? 0 : base.takes() - base.passes(id);
            // A case is judged by most of its takes, here and on the base branch. One failed
            // take of three is what the same instructions do on another day.
            boolean most = 2 * failed >= now.takes();
            boolean mostThere = 2 * failedThere >= base.takes();
            Kind kind;
            if (HARD.stream().anyMatch(check -> now.failed(id, check))) {
                kind = Kind.HARD;
            }
            else if (there.isEmpty()) {
                kind = Kind.NEW;
            }
            else if (failed == 0) {
                kind = failedThere == 0 ? Kind.SAME : Kind.FIXED;
            }
            else if (failed == now.takes() && failedThere > 0 && failedThere < base.takes()) {
                // The failure that somebody accepted failed some takes. This one fails them all.
                kind = Kind.WORSE;
            }
            else if (!most) {
                kind = Kind.UNSTEADY;
            }
            else {
                kind = mostThere ? Kind.STILL : Kind.BROKEN;
            }
            lines.add(named(new Line(kind, id, there, here, ""), accepted, today));
        }
        for (String id : base.cases().keySet()) {
            if (!now.cases().containsKey(id)) {
                lines.add(named(new Line(Kind.REMOVED, id, base.cases().get(id), List.of(), ""), accepted, today));
            }
        }
        return new Verdict(base, now, lines);
    }

    /**
     * A case that fails most of its takes needs a person and a date. With both, a broken or
     * removed case no longer blocks. Without, a case that was only "still failing" blocks as
     * well. An unsteady case needs no name; if it has one, it does not count as new.
     */
    private static Line named(Line line, Map<String, Accepted> accepted, LocalDate today) {
        long failed = line.now().stream().filter(take -> !Scores.OK.equals(take)).count();
        boolean needsAName = switch (line.kind()) {
            case BROKEN, REMOVED, STILL -> true;
            case NEW -> 2 * failed >= line.now().size();
            default -> false;
        };
        Accepted one = accepted == null ? null : accepted.get(line.id());
        boolean inTime = one != null && !one.until().isBefore(today);
        if (accepted == null || (!needsAName && !(line.kind() == Kind.UNSTEADY && inTime))) {
            return line;
        }
        if (one == null) {
            Kind kind = line.kind() == Kind.STILL || line.kind() == Kind.NEW ? Kind.UNNAMED : line.kind();
            return new Line(kind, line.id(), line.base(), line.now(), "nobody has accepted this failure");
        }
        if (!inTime) {
            return new Line(Kind.UNNAMED, line.id(), line.base(), line.now(),
                    "accepted by %s until %s, and that date is over: %s".formatted(one.by(), one.until(), one.why()));
        }
        Kind kind = line.kind() == Kind.BROKEN || line.kind() == Kind.REMOVED ? Kind.ACCEPTED : line.kind();
        return new Line(kind, line.id(), line.base(), line.now(),
                "accepted by %s until %s: %s".formatted(one.by(), one.until(), one.why()));
    }

    public static void main(String[] args) {
        if (args.length < 2 || args.length > 4) {
            System.err.println("usage: Gate <scores of the base branch> <scores of this branch> [<accepted failures> [<today>]]");
            System.exit(2);
        }
        try {
            Map<String, Accepted> accepted = args.length > 2 ? Accepted.read(Path.of(args[2])) : null;
            LocalDate today = args.length > 3 ? LocalDate.parse(args[3]) : LocalDate.now();
            Verdict verdict = compare(Scores.read(Path.of(args[0])), Scores.read(Path.of(args[1])), accepted, today);
            System.out.print(verdict.text());
            System.exit(verdict.blocked() ? 1 : 0);
        }
        catch (RuntimeException e) {
            System.out.println("GATE: BLOCKED, because it could not compare: " + e.getMessage());
            System.exit(2);
        }
    }
}
