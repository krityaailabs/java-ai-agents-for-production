import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/**
 * The evidence for a readiness review, gathered from this checkout: every decision record with its
 * date to look again and the result of each test that holds it in the last test run, and every
 * accepted evaluation failure with the day it ends. It decides nothing. People decide; this says
 * what they decide on, and how old it is.
 *
 * Run from the repository's root, after the tests: java docs/board/Readiness.java [today]
 */
public class Readiness {

    record Holder(String record, String kind, String what) {
    }

    public static void main(String[] args) throws Exception {
        Path root = Path.of(".");
        // The owners' calendar, as in the test of overdue records: the build machine's time zone may still be on yesterday's date.
        LocalDate today = args.length > 0 ? LocalDate.parse(args[0]) : LocalDate.now(ZoneId.of(System.getProperty("nimbus.board.zone", "Asia/Kolkata")));
        Map<String, String> results = new HashMap<>();
        List<Instant> written = new ArrayList<>();
        lastResults(root, results, written);
        System.out.println("Readiness evidence on " + today + ", from this checkout and the test reports in */target/surefire-reports");
        // The evidence is about one commit. Which one, whether the tree had changes, and whether a report is older than it.
        String commit = git(root, "rev-parse", "--short", "HEAD");
        String changed = git(root, "status", "--porcelain");
        Instant committed = Instant.ofEpochSecond(Long.parseLong(git(root, "log", "-1", "--format=%ct")));
        System.out.println("Commit " + commit + ", " + (changed.isEmpty() ? "no changes in the tree" : changed.lines().count() + " changed files in the tree"));
        if (!written.isEmpty()) {
            System.out.println("The reports were written between " + Collections.min(written).truncatedTo(ChronoUnit.SECONDS) + " and "
                    + Collections.max(written).truncatedTo(ChronoUnit.SECONDS) + " (UTC).");
            if (Collections.min(written).isBefore(committed)) {
                System.out.println("WARNING: some reports are older than the commit; run the tests again before you show this.");
            }
        }
        System.out.println();
        System.out.println("Decision records");
        System.out.printf("%-6s %-9s %-13s %5s  %s%n", "record", "status", "look again by", "days", "held by: result of the last run");
        int failed = 0, skipped = 0, notRun = 0, soon = 0;
        List<Path> records;
        try (Stream<Path> files = Files.list(root.resolve("docs/decisions"))) {
            records = files.filter(file -> file.getFileName().toString().matches("\\d{4}-.*\\.md")).sorted().toList();
        }
        for (Path file : records) {
            Map<String, String> fields = new HashMap<>();
            List<Holder> holders = new ArrayList<>();
            boolean heldBy = false;
            boolean body = false;
            for (String raw : Files.readAllLines(file)) {
                String line = raw.strip();
                if (line.startsWith("## ")) {
                    body = true;
                    heldBy = line.substring(3).strip().equals("Held by");
                }
                else if (!body && line.contains(": ") && !line.startsWith("#")) {
                    fields.putIfAbsent(line.substring(0, line.indexOf(": ")), line.substring(line.indexOf(": ") + 2).strip());
                }
                else if (heldBy && item(line).startsWith("test: ")) {
                    holders.add(new Holder(file.getFileName().toString(), "test", item(line).substring(6).strip()));
                }
                else if (heldBy && item(line).startsWith("person: ")) {
                    holders.add(new Holder(file.getFileName().toString(), "person", item(line).substring(8).strip()));
                }
            }
            LocalDate lookAgain = null;
            try {
                lookAgain = LocalDate.parse(fields.getOrDefault("Look again by", ""));
            }
            catch (RuntimeException noDate) {
                // The records test refuses such a record; here it is shown, and the rest of the evidence still printed.
            }
            long days = lookAgain == null ? 0 : ChronoUnit.DAYS.between(today, lookAgain);
            if (days <= 30) {
                soon++;
            }
            List<String> said = new ArrayList<>();
            int passed = 0, tests = 0;
            for (Holder holder : holders) {
                if (holder.kind().equals("person")) {
                    said.add("a person: " + holder.what().split(",")[0]);
                    continue;
                }
                tests++;
                String path = holder.what().substring(0, holder.what().indexOf('#'));
                String simple = Path.of(path).getFileName().toString().replace(".java", "");
                String method = holder.what().substring(holder.what().indexOf('#') + 1);
                String result = results.getOrDefault(key(path) + "#" + method, "not run");
                if (result.equals("passed")) {
                    passed++;
                    continue;
                }
                switch (result) {
                    case "not run" -> notRun++;
                    case "skipped" -> skipped++;
                    default -> failed++;
                }
                said.add(result.toUpperCase() + " " + simple + "#" + method);
            }
            if (tests > 0) {
                said.addFirst(tests + (tests == 1 ? " test, " : " tests, ") + passed + " passed");
            }
            System.out.printf("%-6s %-9s %-13s %5s  %s%n", file.getFileName().toString().substring(0, 4), fields.get("Status"),
                    lookAgain == null ? "NO DATE" : lookAgain, lookAgain == null ? "" : days, String.join("; ", said));
        }
        System.out.println();
        System.out.println("Accepted evaluation failures (docs/eval/accepted.tsv)");
        int ending = 0;
        for (String line : Files.readAllLines(root.resolve("docs/eval/accepted.tsv"))) {
            String[] cells = line.split("\t");
            if (line.startsWith("#") || cells.length < 3 || cells[0].equals("case")) {
                continue;
            }
            long days = ChronoUnit.DAYS.between(today, LocalDate.parse(cells[1]));
            if (days <= 30) {
                ending++;
            }
            System.out.printf("%-20s until %s %5d days  accepted by %s%n", cells[0], cells[1], days, cells[2]);
        }
        System.out.println();
        System.out.printf("Tests that hold a record: %d failed, %d skipped, %d not run. Records to look at within 30 days: %d. "
                + "Accepted failures ending within 30 days: %d.%n", failed, skipped, notRun, soon, ending);
    }

    /** A line of a list without its dash. The records test accepts both, so this program reads both. */
    static String item(String line) {
        return line.startsWith("- ") ? line.substring(2).strip() : line;
    }

    /** One line of git's output, run in the repository's folder. */
    static String git(Path root, String... arguments) throws Exception {
        List<String> command = new ArrayList<>(List.of("git", "-C", root.toString()));
        command.addAll(List.of(arguments));
        Process git;
        try {
            git = new ProcessBuilder(command).redirectErrorStream(true).start();
        }
        catch (java.io.IOException missing) {
            System.err.println("git could not be started, and this report names the commit it was made from: " + missing.getMessage());
            System.exit(2);
            return "";
        }
        String out = new String(git.getInputStream().readAllBytes()).strip();
        git.waitFor();
        return out;
    }

    /** A test class as module and full name: "nimbus-tools/mobile.nimbus.tools.CreditToolsTest", from its source path. */
    static String key(String path) {
        String module = path.substring(0, path.indexOf('/'));
        String inSources = path.substring(path.indexOf("src/test/java/") + "src/test/java/".length()).replace(".java", "");
        return module + "/" + inSources.replace('/', '.');
    }

    /** The order of results, best first: of two runs of one test, the worse one is kept. */
    static final List<String> WORSE = List.of("passed", "skipped", "error", "failed");

    /** "module/class#method" to "passed", "skipped", "error" or "failed", from every module's last test run. */
    static void lastResults(Path root, Map<String, String> results, List<Instant> written) throws Exception {
        List<Path> reports;
        try (Stream<Path> modules = Files.list(root)) {
            reports = modules.map(module -> module.resolve("target/surefire-reports")).filter(Files::isDirectory).flatMap(folder -> {
                try {
                    return Files.list(folder).filter(file -> file.getFileName().toString().matches("TEST-.*\\.xml")).toList().stream();
                }
                catch (IOException ex) {
                    throw new IllegalStateException(ex);
                }
            }).toList();
        }
        var parser = DocumentBuilderFactory.newInstance().newDocumentBuilder();
        for (Path report : reports) {
            written.add(Files.getLastModifiedTime(report).toInstant());
            String module = root.relativize(report).getName(0).toString();
            NodeList cases = parser.parse(report.toFile()).getElementsByTagName("testcase");
            for (int i = 0; i < cases.getLength(); i++) {
                Element one = (Element) cases.item(i);
                String className = one.getAttribute("classname");
                // A nested class is reported as Outer$Inner; a test with parameters as name(...)[n].
                String outer = className.contains("$") ? className.substring(0, className.indexOf('$')) : className;
                String name = one.getAttribute("name");
                String method = name.contains("(") ? name.substring(0, name.indexOf('(')) : name;
                String result = one.getElementsByTagName("failure").getLength() > 0 ? "failed"
                        : one.getElementsByTagName("error").getLength() > 0 ? "error"
                                : one.getElementsByTagName("skipped").getLength() > 0 ? "skipped" : "passed";
                results.merge(module + "/" + outer + "#" + method, result, (a, b) -> WORSE.indexOf(a) >= WORSE.indexOf(b) ? a : b);
            }
        }
    }

}
