package mobile.nimbus.assistant.board;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

/**
 * The decision records are read by an architecture board, and they are only worth reading while
 * they are true. These tests fail when a record is badly formed, when a test it names as its
 * holder does not exist, and when the list in the README has fallen behind the folder.
 */
class DecisionRecordsTest {

    /** The repository's folder: the first folder, from where the test runs upwards, that holds docs/decisions. */
    static final Path ROOT = root();

    static Path root() {
        for (Path here = Path.of("").toAbsolutePath(); here != null; here = here.getParent()) {
            if (Files.isDirectory(here.resolve("docs/decisions"))) {
                return here;
            }
        }
        throw new IllegalStateException("No folder docs/decisions above " + Path.of("").toAbsolutePath());
    }

    /** The annotations that make a method a test that JUnit runs. */
    static final Pattern TEST = Pattern.compile("@(Test|ParameterizedTest|RepeatedTest|TestFactory|TestTemplate)\\b");

    /** The annotations that can keep a test from running, written short or with their package. */
    static final Pattern OFF = Pattern.compile("@(org\\.junit\\.jupiter\\.api\\.(condition\\.)?)?(Disabled|Enabled(If|On|For))");

    /** Whether this line stands between the two ends of a block comment. */
    static boolean commentedOut(List<String> lines, int at) {
        boolean inside = false;
        for (String line : lines.subList(0, at)) {
            String code = line.strip();
            inside = inside ? !code.endsWith("*/") : code.startsWith("/*") && !code.endsWith("*/");
        }
        return inside;
    }

    static final DecisionRecords RECORDS = DecisionRecords.in(ROOT.resolve("docs/decisions"));

    @Test
    void everyRecordHasItsFieldsAndItsParts() {
        List<String> wrong = new ArrayList<>();
        for (DecisionRecords.Record record : RECORDS.all()) {
            record.problems().forEach(problem -> wrong.add(record.file() + ": " + problem));
        }
        assertThat(RECORDS.all()).isNotEmpty();
        assertThat(wrong).as("records that are not in the agreed form").isEmpty();
    }

    @Test
    void everyTestThatARecordNamesExists() throws IOException {
        List<String> missing = new ArrayList<>();
        for (DecisionRecords.Record record : RECORDS.all()) {
            for (DecisionRecords.Holder holder : record.holders()) {
                if (!holder.kind().equals("test")) {
                    continue;
                }
                Path file = holder.file(ROOT);
                if (!Files.isRegularFile(file)) {
                    missing.add(record.file() + ": no file " + ROOT.relativize(file));
                }
                else {
                    String problem = isARunningTest(Files.readAllLines(file), holder.method());
                    if (problem != null) {
                        missing.add(record.file() + ": " + problem + " in " + file.getFileName());
                    }
                }
            }
        }
        assertThat(missing).as("records held by tests that do not exist").isEmpty();
    }

    /**
     * Null when the file has a method of that name that JUnit runs: annotated as a test, not switched off, and not in
     * a comment. Otherwise what is wrong, in words.
     */
    static String isARunningTest(List<String> lines, String method) {
        Pattern declared = Pattern.compile("^\\s*(public\\s+|protected\\s+)?void " + Pattern.quote(method) + "\\(");
        for (int i = 0; i < lines.size(); i++) {
            if (!declared.matcher(lines.get(i)).find()) {
                continue;
            }
            // The annotations right above the method, up to the first line above them that is not an annotation.
            boolean test = false;
            boolean off = false;
            for (int k = i - 1; k >= 0 && lines.get(k).strip().startsWith("@"); k--) {
                test |= TEST.matcher(lines.get(k)).find();
                off |= OFF.matcher(lines.get(k)).find();
            }
            if (!test) {
                return "the method " + method + " is not annotated as a test";
            }
            if (off || lines.stream().anyMatch(line -> line.startsWith("@") && OFF.matcher(line).find())) {
                return "the test " + method + " is switched off";
            }
            if (commentedOut(lines, i)) {
                return "the test " + method + " is in a comment";
            }
            // A test that gives up at its first line is switched off too.
            for (int k = i + 1; k < lines.size() && !lines.get(k).startsWith("    }"); k++) {
                if (lines.get(k).matches("\\s*(Assumptions\\.)?(assumeTrue\\(false|assumeFalse\\(true|abort\\().*")) {
                    return "the test " + method + " is switched off";
                }
            }
            return null;
        }
        return "no test " + method;
    }

    @Test
    void theListInTheReadmeIsTheListOfRecordsWithTheirStatus() throws IOException {
        List<String> listed = new ArrayList<>();
        List<String> wrong = new ArrayList<>();
        Matcher row = Pattern.compile("(?m)^\\| \\[\\d{4}\\]\\((\\d{4}-[a-z0-9-]+\\.md)\\) \\|.*\\| ([^|]+?) \\|\\s*$")
            .matcher(Files.readString(RECORDS.folder().resolve("README.md")));
        while (row.find()) {
            String file = row.group(1);
            String status = row.group(2);
            listed.add(file);
            RECORDS.all().stream().filter(record -> record.file().equals(file)).findFirst()
                .filter(record -> !record.status().equals(status))
                .ifPresent(record -> wrong.add(record.file() + ": the README says " + status + ", the record says " + record.status()));
        }
        assertThat(listed).as("the records that the README lists").containsExactlyElementsOf(RECORDS.all().stream().map(DecisionRecords.Record::file).toList());
        assertThat(wrong).as("statuses in the README that are not the records' own").isEmpty();
    }

    @Test
    void aRecordThatIsReplacedNamesARecordThatExistsAndNumbersAreNotUsedTwice() {
        List<String> numbers = RECORDS.all().stream().map(DecisionRecords.Record::number).toList();
        assertThat(numbers).as("record numbers").doesNotHaveDuplicates();
        for (DecisionRecords.Record record : RECORDS.all()) {
            if (record.status().startsWith("superseded by ")) {
                assertThat(numbers).as(record.file() + " is replaced by").contains(record.status().substring("superseded by ".length()));
            }
            String earlier = record.fields().get("Supersedes");
            if (earlier != null && !earlier.equals("none")) {
                assertThat(numbers).as(record.file() + " replaces").contains(earlier);
            }
        }
    }

    static final String GOOD = """
            # 0042 We do this

            Status: accepted
            Decided: 2026-12-02
            Owner: the owner of the assistant
            Look again by: 2027-06-30
            Supersedes: nothing

            ## The question
            ## What we chose
            ## What it costs
            ## What would change it
            ## Held by
            - person: the owner of the assistant, every quarter
            """;

    static List<String> problemsOf(Path folder, String text) throws IOException {
        Files.writeString(folder.resolve("0042-we-do-this.md"), text);
        return DecisionRecords.in(folder).all().getFirst().problems();
    }

    /** The checker on records that are wrong in one place each. On good ones alone, a checker that finds nothing passes too. */
    @Test
    void aRecordThatIsWrongInOnePlaceIsRefusedForThatPlace(@org.junit.jupiter.api.io.TempDir Path folder) throws IOException {
        assertThat(problemsOf(folder, GOOD)).isEmpty();
        assertThat(problemsOf(folder, GOOD.replace("Status: accepted", "Status: agreed"))).singleElement().asString().contains("status 'agreed'");
        assertThat(problemsOf(folder, GOOD.replace("2027-06-30", "next summer"))).singleElement().asString().contains("Look again by");
        assertThat(problemsOf(folder, GOOD.replace("Owner: the owner of the assistant", "Owner: "))).isNotEmpty();
        assertThat(problemsOf(folder, GOOD.replace("- person: the owner of the assistant, every quarter", "- the team"))).isNotEmpty();
        assertThat(problemsOf(folder, GOOD.replace("## What it costs\n", ""))).singleElement().asString().contains("the parts are");
    }

    @Test
    void aTestThatIsSwitchedOffInAnyOfTheUsualWaysDoesNotHoldARecord() {
        String plain = "    @Test\n    void holds() {\n        check();\n    }";
        assertThat(isARunningTest(plain.lines().toList(), "holds")).isNull();
        for (String off : List.of("    @Disabled\n" + plain, "    @org.junit.jupiter.api.Disabled(\"later\")\n" + plain,
                "    @EnabledIfEnvironmentVariable(named = \"CI\", matches = \"yes\")\n" + plain, "    /*\n" + plain + "\n    */",
                plain.replace("check();", "assumeTrue(false);"))) {
            assertThat(isARunningTest(off.lines().toList(), "holds")).as(off).isNotNull();
        }
    }
}
