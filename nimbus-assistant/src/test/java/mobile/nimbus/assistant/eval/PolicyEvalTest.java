package mobile.nimbus.assistant.eval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import java.util.Map;
import java.util.stream.Stream;

import mobile.nimbus.assistant.eval.EvalRun.Line;
import mobile.nimbus.assistant.eval.EvalRun.Report;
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
 * pieces are in PostgreSQL and are found by the hybrid search. The model's side is recordings,
 * so this test costs nothing and gives the same result every time. It proves that the code, the
 * cases and the checks still fit the answers that were recorded. It does not ask the model
 * anything new: instructions that are changed have no recordings, and the test then fails
 * until somebody has run the evaluation again with a key.
 */
@Testcontainers
@SpringBootTest(properties = { "nimbus.replay.port=18121", "nimbus.policies.store=pgvector",
        "nimbus.policies.search=hybrid" })
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PolicyEvalTest {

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

    Report report;

    @BeforeAll
    void runTheEvaluationOnce() {
        this.index.ingest();
        // Three answers to every case: one answer says too little about a case.
        this.report = this.run.run(this.prompt, 3);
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
        // A failure that we know of and have not repaired is skipped, by name and with its reason.
        // A skipped test is counted and shown in every report of the build; a deleted one is not.
        assumeFalse(KNOWN.containsKey(id), () -> KNOWN.get(id));
        Line line = this.report.line(id);

        assertThat(line.attempts()).allMatch(attempt -> attempt.passed("never") && attempt.passed("audience"));
    }

    /** What is known to fail, and why. This list may only get shorter. */
    static final Map<String, String> KNOWN = Map.of("roam-7-february",
            "with the instructions v1, two takes of three give today's 5 GB for a pack bought in February");

    @Test
    void theCasesThatFailAreExactlyTheOnesWeMeasured() {
        // Measured with the instructions v1: 41 of 43 cases pass in all three takes. The two that
        // do not: cheaper-plan, where one take of three speaks of "sources", and roam-7-february,
        // which is in the list above. This is what was measured, not what we would like, and it
        // is exact in both directions: a case that fails without being named here is a
        // regression, and a named case that passes means that a check, a case or the recordings
        // changed, and somebody has to say which.
        assertThat(this.report.lines()).filteredOn(line -> !line.passed())
            .extracting(line -> line.one().id())
            .containsExactlyInAnyOrder("cheaper-plan", "roam-7-february");
    }
}
