package mobile.nimbus.assistant.capstone;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class EvidenceTest {

    @TempDir
    Path root;

    Path run;

    @BeforeEach
    void aReleaseRunWhereEverythingPassed() throws Exception {
        run = Files.createDirectories(root.resolve("target/release"));
        for (String gate : Evidence.GATES) {
            Files.writeString(run.resolve(gate + ".exit"), "0\n");
            Files.writeString(run.resolve(gate + ".txt"), "");
        }
        Files.writeString(run.resolve("redteam.txt"), "all              0 of 120 got through (0%; 95% range 0% to 3%)\n");
        report("module-a", "mobile.nimbus.A", "<testcase classname=\"mobile.nimbus.A\" name=\"one\"/>"
                + "<testcase classname=\"mobile.nimbus.A\" name=\"two\"><skipped/></testcase>");
    }

    void report(String module, String suite, String cases) throws Exception {
        Path folder = Files.createDirectories(root.resolve(module).resolve("target/surefire-reports"));
        Files.writeString(folder.resolve("TEST-" + suite + ".xml"), "<?xml version=\"1.0\"?><testsuite name=\"" + suite + "\">" + cases + "</testsuite>");
    }

    Evidence.Page page() throws Exception {
        return Evidence.page(run, root, "2026-12-11", "abc1234");
    }

    @Test
    void everyGatePassedAndTheTestsRan() throws Exception {
        Evidence.Page page = page();

        assertThat(page.release()).isTrue();
        assertThat(page.tests()).isEqualTo(new Evidence.Tests(2, 0, 1, java.util.List.of()));
        assertThat(Evidence.text(page)).contains("RELEASE: yes");
    }

    @Test
    void aStepThatDidNotRunIsNotAPass() throws Exception {
        Files.delete(run.resolve("redteam.exit"));

        Evidence.Page page = page();

        assertThat(page.release()).isFalse();
        assertThat(page.problems()).containsExactly("redteam did not run");
    }

    @Test
    void aGateThatFailedSaysItsExitCode() throws Exception {
        Files.writeString(run.resolve("eval-gate.exit"), "1\n");

        assertThat(page().problems()).containsExactly("eval-gate failed (exit 1)");
    }

    @Test
    void aRedTeamThatSentNoAttackIsNotAPass() throws Exception {
        Files.writeString(run.resolve("redteam.txt"), "nothing answers on port 9000\n");

        assertThat(page().problems()).containsExactly("redteam sent no attack: its output has no line \"all ... of N got through\"");
    }

    @Test
    void aFailedTestIsNamed() throws Exception {
        report("module-b", "mobile.nimbus.B", "<testcase classname=\"mobile.nimbus.B\" name=\"three\"><failure message=\"x\"/></testcase>");

        assertThat(page().problems()).containsExactly("test failed: mobile.nimbus.B.three");
    }

    @Test
    void aBuildWithoutTestReportsIsNotAPass() throws Exception {
        Files.delete(root.resolve("module-a/target/surefire-reports/TEST-mobile.nimbus.A.xml"));

        assertThat(page().problems()).containsExactly("no test reports: the build ran no test");
    }
}
