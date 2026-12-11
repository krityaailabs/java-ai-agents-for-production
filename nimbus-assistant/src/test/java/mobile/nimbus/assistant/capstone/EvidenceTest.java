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

    void signedFiles() throws Exception {
        Files.createDirectories(root.resolve("docs/eval"));
        Files.writeString(root.resolve("docs/eval/accepted.tsv"), "# comment\ncase\tuntil\taccepted by\twhy\n"
                + "pack-by-mistake\t2026-12-31\towner of the roaming rules\tone month\n");
        Files.createDirectories(root.resolve("docs/security"));
        Files.writeString(root.resolve("docs/security/threats.tsv"), "id\tthreat\twhere\tstride\towasp\tstatus\towner\tcontrols\tevidence\n"
                + "T08\tx\tF1\tT\tLLM01\taccepted\tadvisers' desk\tshown as the request\tcase:a,until:2027-03-31\n"
                + "T09\tx\tF1\tT\tLLM01\tpartly\tbilling team\ta token\tuntil:2020-01-01\n");
        Files.createDirectories(root.resolve("docs/decisions"));
        Files.writeString(root.resolve("docs/decisions/0008-a-loop.md"), "# 0008 A loop\n\nStatus: accepted\nDecided: 2026-11-27\n"
                + "Owner: the owner of the self-service assistant\nLook again by: 2027-02-28\n");
        Files.writeString(root.resolve("docs/decisions/0001-old.md"), "# 0001 Old\n\nStatus: replaced by 0008\n"
                + "Owner: nobody now\nLook again by: 2020-01-01\n");
    }

    @Test
    void theEvidenceSaysUntilWhenItHolds() throws Exception {
        signedFiles();

        Evidence.Page page = Evidence.page(run, root, "2026-12-11", "abc1234");

        assertThat(page.release()).isTrue();
        assertThat(page.holdsUntil()).isEqualTo(new Evidence.Signed("accepted evaluation failure pack-by-mistake",
                "owner of the roaming rules", java.time.LocalDate.parse("2026-12-31")));
        assertThat(Evidence.signed(root)).extracting(Evidence.Signed::what).containsExactlyInAnyOrder(
                "accepted evaluation failure pack-by-mistake", "accepted threat T08", "decision record 0008");
    }

    @Test
    void aSignatureThatHasEndedStopsTheRelease() throws Exception {
        signedFiles();

        Evidence.Page page = Evidence.page(run, root, "2027-01-15", "abc1234");

        assertThat(page.release()).isFalse();
        assertThat(page.problems()).containsExactly("accepted evaluation failure pack-by-mistake: signed by "
                + "owner of the roaming rules until 2026-12-31, which has passed");
        assertThat(page.holdsUntil().what()).isEqualTo("decision record 0008");
    }

    @Test
    void theLastDayOfASignatureStillHolds() throws Exception {
        signedFiles();

        assertThat(Evidence.page(run, root, "2026-12-31", "abc1234").release()).isTrue();
        assertThat(Evidence.page(run, root, "2027-01-01", "abc1234").release()).isFalse();
    }

    @Test
    void aBuildWithoutTestReportsIsNotAPass() throws Exception {
        Files.delete(root.resolve("module-a/target/surefire-reports/TEST-mobile.nimbus.A.xml"));

        assertThat(page().problems()).containsExactly("no test reports: the build ran no test");
    }
}
