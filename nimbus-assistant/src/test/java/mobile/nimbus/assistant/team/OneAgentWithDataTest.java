package mobile.nimbus.assistant.team;

import static org.assertj.core.api.Assertions.assertThat;

import mobile.nimbus.assistant.loop.ContractStandIn;
import mobile.nimbus.assistant.policy.PolicyIndex;
import mobile.nimbus.assistant.team.Design.Reply;
import mobile.nimbus.assistant.team.TeamCase.Outcome;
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
 * Decision record 0009 chose one agent that gets the policy extracts as data, the setting
 * {@code nimbus.team.one.pieces=data}. This test holds that choice: the questions on which the
 * same agent with extracts as words held its answer back are answered right with data. From
 * section 16's recordings, with no key.
 */
@Testcontainers
@SpringBootTest(properties = { "nimbus.replay.port=18262", "nimbus.replay.max-delay-ms=0", "nimbus.policies.store=pgvector",
        "nimbus.policies.search=hybrid", "nimbus.team.one.pieces=data" })
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class OneAgentWithDataTest {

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

    @BeforeAll
    void theDocumentsAreStored() {
        this.index.ingest();
    }

    private Outcome scored(String id) {
        TeamCase one = this.comparison.cases().stream().filter(it -> it.id().equals(id)).findFirst().orElseThrow();
        Reply reply = this.comparison.design("one").answer(TeamComparison.CUSTOMER, one.question());
        return one.score(reply.answer());
    }

    @Test
    void theOneAgentWithExtractsAsDataAnswersTheRuleThatItHeldBackAsWords() {
        assertThat(scored("late-fee")).isEqualTo(Outcome.RIGHT);
    }

    @Test
    void theOneAgentWithExtractsAsDataAnswersBothHalvesOfAQuestion() {
        assertThat(scored("owe-and-late")).isEqualTo(Outcome.RIGHT);
    }

}
