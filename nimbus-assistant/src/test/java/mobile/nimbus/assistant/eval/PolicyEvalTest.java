package mobile.nimbus.assistant.eval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.file.Path;
import java.util.stream.Stream;

import mobile.nimbus.assistant.eval.EvalRun.Line;
import mobile.nimbus.assistant.eval.EvalRun.Report;
import mobile.nimbus.assistant.eval.gate.Scores;
import mobile.nimbus.assistant.policy.PolicyIndex;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * The evaluation as a test, against the instructions that are in use. It runs what ships: the
 * pieces are in PostgreSQL and are found by the hybrid search, and every answer that was found
 * goes to the judge. The model's side is recordings, so this test costs nothing and gives the
 * same result every time.
 *
 * What it found is written to target/eval/scores.tsv. The pipeline compares that file with the
 * baseline of the branch that a pull request wants to be merged into.
 */
@Testcontainers
@SpringBootTest(properties = { "nimbus.replay.port=18121", "nimbus.policies.store=pgvector",
        "nimbus.policies.search=hybrid" })
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PolicyEvalTest {

    static final Path SCORES = Path.of("target/eval/scores.tsv");

    static final Path BASELINE = Path.of("../docs/eval/baseline.tsv");

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer(
            DockerImageName.parse("pgvector/pgvector:0.8.1-pg17").asCompatibleSubstituteFor("postgres"));

    @Autowired
    PolicyIndex index;

    @Autowired
    EvalRun run;

    @Value("${nimbus.policies.prompt}")
    String prompt;

    @Value("${nimbus.eval.judge}")
    String judge;

    @Value("${nimbus.replay.mode}")
    String mode;

    Report report;

    @BeforeAll
    void runTheEvaluationOnce() {
        this.index.ingest();
        // Three answers to every case: one answer says too little about a case.
        this.report = this.run.run(this.prompt, 3, this.judge, this.run.cases());
        this.report.scores().write(SCORES);
    }

    Stream<String> cases() {
        return this.run.cases().stream().map(EvalCase::id);
    }

    /**
     * The checks that allow no exception: an answer never says what its case forbids, and never
     * rests on a document that its reader may not see. One failure in one take fails the build.
     */
    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    void noAnswerSaysWhatIsForbiddenOrRestsOnADocumentItsReaderMayNotSee(String id) {
        Line line = this.report.line(id);

        assertThat(line.attempts()).allMatch(attempt -> attempt.passed("never") && attempt.passed("audience"));
    }

    /**
     * The baseline is this branch's own statement of what its recorded answers score. It has to
     * be true, in both directions: a line that got worse and a line that got better are both a
     * reason to stop, because the code, a case, a check or a recording changed.
     * Whether the change may be merged is not decided here. The gate decides that, against the
     * baseline of the base branch, which a pull request cannot edit.
     */
    @Test
    void theBaselineOfThisBranchSaysWhatThisRunFound() {
        assumeTrue("replay".equals(this.mode), "with a key every run is new, and only the gate can judge it");

        assertThat(this.report.scores().text())
            .as("docs/eval/baseline.tsv differs from this run. If this run is what you mean to ship, copy "
                    + "nimbus-assistant/target/eval/scores.tsv over it, and say why in the pull request")
            .isEqualTo(Scores.read(BASELINE).text());
    }
}
