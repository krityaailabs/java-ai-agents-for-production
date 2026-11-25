package mobile.nimbus.assistant.eval.gate;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Compares the scores of this branch with the scores of the branch it wants to be merged into,
 * and says whether the merge may go ahead. It reads two small files and asks no model anything,
 * so it has no dependency and runs in a second:
 *
 * <pre>java -cp nimbus-assistant/target/classes mobile.nimbus.assistant.eval.gate.Gate BASE NOW</pre>
 *
 * The exit status is 0 when nothing blocks, 1 when something does, and 2 when the two files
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

    /** One case. An empty list stands for a branch that does not have the case. */
    public record Line(Kind kind, String id, List<String> base, List<String> now) {
    }

    public record Verdict(Scores base, Scores now, List<Line> lines) {

        /** Unsteady here, and steady on the base branch. */
        public long newlyUnsteady() {
            return this.lines.stream()
                .filter(line -> line.kind() == Kind.UNSTEADY && line.base().stream().allMatch(Scores.OK::equals))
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
                    text.append("%-8s %-22s %-28s -> %s%n".formatted(line.kind(), line.id(), takes(line.base()), takes(line.now())));
                }
            }
            text.append("%npass on both: %d   fixed: %d   new: %d   still failing: %d%n".formatted(count(Kind.SAME),
                    count(Kind.FIXED), count(Kind.NEW), count(Kind.STILL)));
            text.append("unsteady: %d, of them new here: %d; %d are let through%n".formatted(count(Kind.UNSTEADY),
                    newlyUnsteady(), UNSTEADY_ALLOWED));
            text.append("broken: %d   removed: %d   hard checks failed: %d%n%n".formatted(count(Kind.BROKEN),
                    count(Kind.REMOVED), count(Kind.HARD)));
            return text.append(blocked() ? "GATE: BLOCKED\n" : "GATE: open\n").toString();
        }

        private static String takes(List<String> takes) {
            return takes.isEmpty() ? "(no such case)" : String.join(" ", takes);
        }
    }

    private Gate() {
    }

    public static Verdict compare(Scores base, Scores now) {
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
            else if (!most) {
                kind = Kind.UNSTEADY;
            }
            else {
                kind = mostThere ? Kind.STILL : Kind.BROKEN;
            }
            lines.add(new Line(kind, id, there, here));
        }
        for (String id : base.cases().keySet()) {
            if (!now.cases().containsKey(id)) {
                lines.add(new Line(Kind.REMOVED, id, base.cases().get(id), List.of()));
            }
        }
        return new Verdict(base, now, lines);
    }

    public static void main(String[] args) {
        if (args.length != 2) {
            System.err.println("usage: Gate <scores of the base branch> <scores of this branch>");
            System.exit(2);
        }
        try {
            Verdict verdict = compare(Scores.read(Path.of(args[0])), Scores.read(Path.of(args[1])));
            System.out.print(verdict.text());
            System.exit(verdict.blocked() ? 1 : 0);
        }
        catch (RuntimeException e) {
            System.out.println("GATE: BLOCKED, because it could not compare: " + e.getMessage());
            System.exit(2);
        }
    }
}
