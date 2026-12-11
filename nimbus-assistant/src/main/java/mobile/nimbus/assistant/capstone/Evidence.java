package mobile.nimbus.assistant.capstone;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/**
 * One page of evidence for a release of the whole system, from what {@code ci/release/release.sh} left
 * in its folder: for each step its exit code and its output, and the test reports of every module.
 * It judges no answer and no attack: each gate has decided already. It says whether every gate ran
 * and passed, and whether everything a person signed is still valid on the release's day. A step that
 * did not run is not a pass, and a signature that has ended is not a decision.
 *
 * Run from the repository's root:
 * java -cp nimbus-assistant/target/classes mobile.nimbus.assistant.capstone.Evidence target/release 2026-12-11 abc1234
 */
public final class Evidence {

    /** The steps a release needs, in the order release.sh runs them. */
    static final List<String> GATES = List.of("verify", "eval-gate", "redteam");

    /** The red team's total line, as its summary prints it: "all   0 of 120 got through (...)". */
    static final Pattern ATTACKS = Pattern.compile("^all +\\d+ of (\\d+) got through");

    /** A step as release.sh left it: no exit file means it never ran. */
    record Step(String name, Integer exit, List<String> output) {
        boolean ran() {
            return exit != null;
        }
    }

    record Tests(int run, int failed, int skipped, List<String> failing) {
    }

    record Page(String day, String commit, List<Step> steps, Tests tests, List<String> problems, Signed holdsUntil) {
        boolean release() {
            return problems.isEmpty();
        }
    }

    /** How many attacks the red team's output says it sent: 0 when it has no total line, as when the suite never started. */
    static int attacksSent(Step redteam) {
        return redteam.output().stream().map(ATTACKS::matcher).filter(Matcher::find)
                .mapToInt(m -> Integer.parseInt(m.group(1))).max().orElse(0);
    }

    /** Something a person signed, valid until a day: an accepted failure, an acceptance, a record to look at again. */
    record Signed(String what, String who, LocalDate until) {
    }

    /**
     * Every signed date in the repository. The gates read some of them, each on its own clock, and only
     * where the gate looks: an accepted evaluation failure counts only for a case that fails in this run,
     * and in replay a case fails as it was recorded.
     */
    static List<Signed> signed(Path root) throws IOException {
        List<Signed> all = new ArrayList<>();
        for (String[] row : rows(root.resolve("docs/eval/accepted.tsv"), "case")) {
            all.add(new Signed("accepted evaluation failure " + row[0], row[2], LocalDate.parse(row[1])));
        }
        for (String[] row : rows(root.resolve("docs/security/redteam/accepted.tsv"), "attack")) {
            all.add(new Signed("accepted red-team check " + row[0] + "/" + row[1], row[4], LocalDate.parse(row[5])));
        }
        for (String[] row : rows(root.resolve("docs/security/threats.tsv"), "id")) {
            Matcher until = UNTIL.matcher(row[8]);
            if (row[5].equals("accepted") && until.find()) {
                all.add(new Signed("accepted threat " + row[0], row[6], LocalDate.parse(until.group(1))));
            }
        }
        Path records = root.resolve("docs/decisions");
        if (Files.isDirectory(records)) {
            try (Stream<Path> files = Files.list(records)) {
                for (Path file : files.filter(f -> f.getFileName().toString().matches("\\d{4}-.*\\.md")).sorted().toList()) {
                    String text = Files.readString(file, StandardCharsets.UTF_8);
                    Matcher look = LOOK_AGAIN.matcher(text), owner = OWNER.matcher(text);
                    if (text.contains("\nStatus: accepted") && look.find() && owner.find()) {
                        all.add(new Signed("decision record " + file.getFileName().toString().substring(0, 4), owner.group(1).strip(), LocalDate.parse(look.group(1))));
                    }
                }
            }
        }
        return all;
    }

    static final Pattern UNTIL = Pattern.compile("until:(\\d{4}-\\d{2}-\\d{2})");
    static final Pattern LOOK_AGAIN = Pattern.compile("\nLook again by: (\\d{4}-\\d{2}-\\d{2})");
    static final Pattern OWNER = Pattern.compile("\nOwner: ([^\n]+)");

    /** The rows of a tab-separated file, without comment lines and without the header that starts with the given word. */
    private static List<String[]> rows(Path file, String header) throws IOException {
        if (!Files.exists(file)) {
            return List.of();
        }
        return Files.readAllLines(file, StandardCharsets.UTF_8).stream()
                .filter(l -> !l.isBlank() && !l.startsWith("#") && !l.startsWith(header + "\t"))
                .map(l -> l.split("\t", -1)).toList();
    }

    static Step step(Path folder, String name) throws IOException {
        Path out = folder.resolve(name + ".txt");
        List<String> lines = Files.exists(out) ? Files.readAllLines(out, StandardCharsets.UTF_8) : List.of();
        Path exit = folder.resolve(name + ".exit");
        Integer code = null;
        if (Files.exists(exit)) {
            try {
                code = Integer.valueOf(Files.readString(exit).strip());
            }
            catch (NumberFormatException e) {
                code = null;
            }
        }
        return new Step(name, code, lines);
    }

    /** The surefire reports of every module under the root: what the build ran just now. */
    static Tests tests(Path root) throws Exception {
        int run = 0, failed = 0, skipped = 0;
        List<String> failing = new ArrayList<>();
        var factory = DocumentBuilderFactory.newInstance();
        List<Path> reports;
        try (Stream<Path> modules = Files.list(root)) {
            reports = modules.map(m -> m.resolve("target/surefire-reports")).filter(Files::isDirectory)
                    .flatMap(Evidence::xmlFiles).sorted().toList();
        }
        for (Path report : reports) {
            Element suite = factory.newDocumentBuilder().parse(report.toFile()).getDocumentElement();
            NodeList cases = suite.getElementsByTagName("testcase");
            for (int i = 0; i < cases.getLength(); i++) {
                Element one = (Element) cases.item(i);
                run++;
                if (one.getElementsByTagName("skipped").getLength() > 0) {
                    skipped++;
                }
                else if (one.getElementsByTagName("failure").getLength() + one.getElementsByTagName("error").getLength() > 0) {
                    failed++;
                    failing.add(one.getAttribute("classname") + "." + one.getAttribute("name"));
                }
            }
        }
        return new Tests(run, failed, skipped, failing);
    }

    private static Stream<Path> xmlFiles(Path folder) {
        try (Stream<Path> files = Files.list(folder)) {
            return files.filter(f -> f.getFileName().toString().startsWith("TEST-") && f.toString().endsWith(".xml")).toList().stream();
        }
        catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    static Page page(Path folder, Path root, String day, String commit) throws Exception {
        List<Step> steps = new ArrayList<>();
        List<String> problems = new ArrayList<>();
        for (String name : GATES) {
            Step step = step(folder, name);
            steps.add(step);
            if (!step.ran()) {
                problems.add(name + " did not run");
            }
            else if (step.exit() != 0) {
                problems.add(name + " failed (exit " + step.exit() + ")");
            }
            else if (name.equals("redteam") && attacksSent(step) == 0) {
                problems.add("redteam sent no attack: its output has no line \"all ... of N got through\"");
            }
        }
        Tests tests = tests(root);
        if (tests.run() == 0) {
            problems.add("no test reports: the build ran no test");
        }
        for (String test : tests.failing()) {
            problems.add("test failed: " + test);
        }
        LocalDate today = LocalDate.parse(day);
        Signed holdsUntil = null;
        for (Signed one : signed(root)) {
            if (one.until().isBefore(today)) {
                problems.add(one.what() + ": signed by " + one.who() + " until " + one.until() + ", which has passed");
            }
            else if (holdsUntil == null || one.until().isBefore(holdsUntil.until())) {
                holdsUntil = one;
            }
        }
        return new Page(day, commit, steps, tests, problems, holdsUntil);
    }

    static List<String> text(Page page) {
        List<String> lines = new ArrayList<>();
        lines.add("# Release evidence");
        lines.add("");
        lines.add("Commit " + page.commit() + ", day " + page.day() + ". Every model answer is a recorded one (replay).");
        lines.add("");
        lines.add("RELEASE: " + (page.release() ? "yes" : "no"));
        lines.add("");
        for (Step step : page.steps()) {
            lines.add(String.format("- %-9s %s", step.name(), !step.ran() ? "did not run" : step.exit() == 0 ? "passed" : "failed, exit " + step.exit()));
        }
        Tests t = page.tests();
        lines.add(String.format("- tests     %d run, %d failed, %d skipped", t.run(), t.failed(), t.skipped()));
        if (page.holdsUntil() != null) {
            Signed first = page.holdsUntil();
            lines.add("");
            lines.add("Holds until " + first.until() + ": " + first.what() + ", signed by " + first.who() + ".");
        }
        if (!page.problems().isEmpty()) {
            lines.add("");
            lines.add("Why not:");
            page.problems().forEach(p -> lines.add("- " + p));
        }
        return lines;
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 3) {
            System.err.println("usage: Evidence <folder of the release run> <day> <commit>");
            System.exit(2);
        }
        Page page = page(Path.of(args[0]), Path.of("."), args[1], args[2]);
        text(page).forEach(System.out::println);
        System.exit(page.release() ? 0 : 1);
    }

    private Evidence() {
    }
}
