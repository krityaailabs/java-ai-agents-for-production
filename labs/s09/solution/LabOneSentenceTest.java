package mobile.nimbus.assistant.eval;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.regex.Pattern;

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
 * The lab of section 9, solved. The instructions "lab" promise one short sentence. Nothing in
 * the evaluation checked that promise until this test did.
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

    private static final Pattern END_OF_SENTENCE = Pattern.compile("[.!?](\\s+|$)");

    /**
     * The note that an adviser's answer must end with. It is a sentence that another line of
     * the same instructions asks for, so it cannot count against "one sentence". The first
     * version of this method counted it, and the test failed for four answers to advisers.
     */
    private static final String NOTE = "From a document for advisers only.";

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
        return this.report.lines()
            .stream()
            .flatMap(line -> line.attempts().stream())
            .filter(attempt -> attempt.answer().found())
            .map(attempt -> attempt.answer().answer())
            .filter(answer -> END_OF_SENTENCE.matcher(answer.replace(NOTE, "").strip()).results().count() > 1)
            .toList();
    }

    @Test
    void everyAnswerIsOneSentence() {
        assertThat(longer()).isEmpty();
    }
}
