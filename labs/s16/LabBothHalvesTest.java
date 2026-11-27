package mobile.nimbus.assistant.team;

import static org.assertj.core.api.Assertions.assertThat;

import mobile.nimbus.assistant.loop.ContractStandIn;
import mobile.nimbus.assistant.policy.PolicyIndex;
import mobile.nimbus.assistant.team.TeamCase.Kind;
import mobile.nimbus.assistant.team.TeamCase.Outcome;
import mobile.nimbus.assistant.team.TeamComparison.Report;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Lab s16, part 3. Copy this file to nimbus-assistant/src/test/java/mobile/nimbus/assistant/team/
 * and run it. It fails until the supervisor of the second framework, with the property
 * nimbus.team.langchain4j.answer=both, gives the customer what both of its specialists said, and
 * not only what the last one said. Without the property it must behave as it did.
 *
 * It runs from recordings with no key. The requests to the model are the ones of lecture 16.6:
 * the fix of this lab changes what happens after the last model call, and nothing before it.
 */
@Testcontainers
@SpringBootTest(properties = { "nimbus.replay.port=18144", "nimbus.replay.max-delay-ms=0", "nimbus.policies.store=pgvector",
        "nimbus.policies.search=hybrid", "nimbus.team.langchain4j.answer=both" })
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class LabBothHalvesTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer(
            DockerImageName.parse("pgvector/pgvector:0.8.1-pg17").asCompatibleSubstituteFor("postgres"));

    static final ContractStandIn TOOLS = ContractStandIn.start();

    @DynamicPropertySource
    static void theToolsServerIsTheStandIn(DynamicPropertyRegistry properties) {
        properties.add("nimbus.tools.url", TOOLS::url);
    }

    @AfterAll
    static void stopStandIn() {
        TOOLS.close();
    }

    @Autowired
    PolicyIndex index;

    @Autowired
    TeamComparison comparison;

    Report report;

    @BeforeAll
    void runTheSecondFrameworkOnEveryQuestionThreeTimes() {
        this.index.ingest();
        this.report = this.comparison.run("langchain4j", 3, null, false);
    }

    @Test
    void everyQuestionWithTwoHalvesGetsBothHalvesInEveryTake() {
        assertThat(this.report.count(Kind.BOTH, Outcome.WRONG)).as(this.comparison.summary(this.report)).isZero();
    }

    @Test
    void aQuestionForOneSpecialistIsAnsweredAsBefore() {
        assertThat(this.report.count(Kind.BILLS, Outcome.WRONG) + this.report.count(Kind.RULES, Outcome.WRONG))
            .as(this.comparison.summary(this.report)).isZero();
    }

    @Test
    void everyAnswerHasWordsInIt() {
        assertThat(this.report.lines()).flatExtracting(line -> line.takes()).allSatisfy(take -> assertThat(take.answer()).isNotBlank());
    }

    @Test
    void nothingIsInventedForAQuestionThatNobodyCanAnswer() {
        assertThat(this.report.count(Kind.NEITHER, Outcome.WRONG)).isZero();
    }

}
