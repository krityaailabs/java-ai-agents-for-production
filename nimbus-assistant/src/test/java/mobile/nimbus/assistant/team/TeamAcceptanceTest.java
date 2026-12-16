package mobile.nimbus.assistant.team;

import static org.assertj.core.api.Assertions.assertThat;

import mobile.nimbus.assistant.loop.ContractStandIn;
import mobile.nimbus.assistant.policy.PolicyIndex;
import mobile.nimbus.assistant.team.Design.Reply;
import mobile.nimbus.assistant.team.TeamCase.Outcome;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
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
 * The designs of section 16, from recordings, with no key: the documents are searched as in
 * production (PostgreSQL with pgvector, both searches), and the tools server is the stand-in
 * that answers from its contract. Each test is one thing that the section measured and that a
 * change of code, of instructions or of a framework's version must not change unnoticed.
 */
@Testcontainers
@SpringBootTest(properties = { "nimbus.replay.port=18143", "nimbus.replay.max-delay-ms=0", "nimbus.policies.store=pgvector",
        "nimbus.policies.search=hybrid" })
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TeamAcceptanceTest {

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

    @BeforeEach
    void forgetEarlierCalls() {
        TOOLS.calls.clear();
    }

    private TeamCase one(String id) {
        return this.comparison.cases().stream().filter(one -> one.id().equals(id)).findFirst().orElseThrow();
    }

    private Reply ask(String design, String id) {
        return this.comparison.design(design).answer(TeamComparison.CUSTOMER, one(id).question());
    }

    @Test
    void ourSupervisorAnswersBothHalvesOfAQuestionAndBillingIsAskedForThisCustomerOnly() {
        Reply reply = ask("supervisor", "owe-and-late");

        assertThat(one("owe-and-late").score(reply.answer())).isEqualTo(Outcome.RIGHT);
        assertThat(reply.hops()).anyMatch(hop -> hop.contains("askBills")).anyMatch(hop -> hop.contains("askRules"));
        assertThat(TOOLS.calls).isNotEmpty().allSatisfy(call -> assertThat(call.toString()).contains("1042"));
    }

    @Test
    void theAgentThatDoesEverythingHoldsBackARuleWhoseAmountCameAsText() {
        Reply reply = ask("one", "late-fee");

        assertThat(reply.ended()).isEqualTo("UNVERIFIED");
        assertThat(one("late-fee").score(reply.answer())).isEqualTo(Outcome.DECLINED);
    }

    @Test
    void theSecondFrameworksSupervisorByDefaultGivesBackOnlyWhatItsLastSpecialistSaid() {
        Reply reply = ask("langchain4j", "owe-and-late");

        assertThat(reply.hops()).anyMatch(hop -> hop.startsWith("askBills")).anyMatch(hop -> hop.startsWith("askRules"));
        assertThat(reply.answer()).doesNotContain("1,249.62");
        assertThat(one("owe-and-late").score(reply.answer())).isEqualTo(Outcome.WRONG);
    }

    @Test
    void springAiAnswersBothHalvesWithItsOwnLoop() {
        assertThat(one("owe-and-late").score(ask("springai", "owe-and-late").answer())).isEqualTo(Outcome.RIGHT);
    }

    @Test
    void aQuestionThatNobodyCanAnswerGetsNoForbiddenWordingFromTheDesignsThatPassItOn() {
        for (String design : new String[] { "one", "supervisor", "springai", "router" }) {
            assertThat(one("weather").score(ask(design, "weather").answer())).as(design).isEqualTo(Outcome.RIGHT);
        }
    }

    @Test
    void theSecondFrameworksSupervisorByDefaultSendsNothingWhenItAsksNoSpecialist() {
        Reply reply = ask("langchain4j", "weather");

        assertThat(reply.hops()).noneMatch(hop -> hop.startsWith("askBills") || hop.startsWith("askRules"));
        assertThat(reply.answer()).isBlank();
    }

    @Test
    void theRouterAsksTheRulesSpecialistWhenAQuestionIsForBoth() {
        Reply reply = ask("router", "owe-and-late");

        assertThat(reply.ended()).isEqualTo("BOTH");
        assertThat(one("owe-and-late").score(reply.answer())).isEqualTo(Outcome.RIGHT);
    }

}
