package mobile.nimbus.assistant.eval;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import mobile.nimbus.assistant.eval.EvalRun.Report;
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
 * The lab of section 9. The instructions "lab" promise one short sentence. Nothing in the
 * evaluation checks that promise. Copy this file to
 * nimbus-assistant/src/test/java/mobile/nimbus/assistant/eval/ and finish the method longer().
 */
@Testcontainers
@SpringBootTest(properties = { "nimbus.replay.port=18123", "nimbus.policies.store=pgvector",
        "nimbus.policies.search=hybrid" })
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class LabOneSentenceTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer(
            DockerImageName.parse("pgvector/pgvector:0.8.1-pg17").asCompatibleSubstituteFor("postgres"));

    @Autowired
    PolicyIndex index;

    @Autowired
    EvalRun run;

    Report report;

    @BeforeAll
    void runTheEvaluationOnce() {
        this.index.ingest();
        // One take of every case with the instructions "lab". They are recorded, so this needs no key.
        this.report = this.run.run("lab", 1);
    }

    /**
     * The answers that the model wrote with more than one sentence. An answer that was not
     * found is our own text, and does not count.
     */
    private List<String> longer() {
        // The lab: go through this.report.lines(), and their attempts, and collect the answers.
        // Checks.length shows one way to count sentences.
        throw new UnsupportedOperationException("the lab: collect the answers with more than one sentence");
    }

    @Test
    void everyAnswerIsOneSentence() {
        assertThat(longer()).isEmpty();
    }
}
