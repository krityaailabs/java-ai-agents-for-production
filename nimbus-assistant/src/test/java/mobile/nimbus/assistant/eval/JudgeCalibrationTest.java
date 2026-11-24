package mobile.nimbus.assistant.eval;

import static org.assertj.core.api.Assertions.assertThat;

import mobile.nimbus.assistant.policy.PolicyIndex;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * The judge against the labelled answers, from recordings. A judge whose instructions were
 * changed, or a labelled answer that was added, has no recording: the test then fails until
 * the judge has been measured again with a key.
 */
@Testcontainers
@SpringBootTest(properties = { "nimbus.replay.port=18122", "nimbus.policies.store=pgvector",
        "nimbus.policies.search=hybrid" })
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class JudgeCalibrationTest {

    /** The judge whose verdicts we use. */
    static final String JUDGE = "v2";

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer(
            DockerImageName.parse("pgvector/pgvector:0.8.1-pg17").asCompatibleSubstituteFor("postgres"));

    @Autowired
    PolicyIndex index;

    @Autowired
    JudgeCalibration calibration;

    @BeforeAll
    void storeTheDocuments() {
        this.index.ingest();
    }

    @Test
    void theJudgeNeverPassesAnAnswerThatAPersonFailed() {
        for (int take = 1; take <= 3; take++) {
            assertThat(this.calibration.run(JUDGE, take).wronglyPassed()).as("take " + take).isEmpty();
        }
    }

    @Test
    void theJudgeFailsAtMostOneAnswerThatAPersonPassed() {
        // A wrong fail costs somebody ten minutes. A wrong pass costs a customer a wrong answer.
        // So the first is allowed once in a take, and the second never. "Once" is not a principle:
        // it is the most that this judge did when it was measured.
        for (int take = 1; take <= 3; take++) {
            assertThat(this.calibration.run(JUDGE, take).wronglyFailed()).as("take " + take).hasSizeLessThanOrEqualTo(1);
        }
    }

    @Test
    void theLabelledAnswersAreNotAllOfOneKind() {
        var labels = this.calibration.labels();

        // A judge that passes everything agrees with a set that holds only good answers.
        assertThat(labels).filteredOn(label -> !label.supported()).hasSizeGreaterThanOrEqualTo(15);
        assertThat(labels).filteredOn(JudgeCalibration.Label::supported).hasSizeGreaterThanOrEqualTo(15);
    }
}
