package mobile.nimbus.assistant.credit;

import static org.assertj.core.api.Assertions.assertThat;

import mobile.nimbus.assistant.credit.CreditController.Decision;
import mobile.nimbus.assistant.credit.CreditController.Request;
import mobile.nimbus.assistant.credit.CreditController.Story;
import mobile.nimbus.assistant.loop.ContractStandIn;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;

/**
 * The questions an architecture board, an auditor or a complaints officer asks about one credit,
 * months after the customer was answered. Each test is one question, answered from the trail
 * alone: by then the run is deleted, and billing's rows may have changed.
 *
 * One credit is asked for, approved and written before the tests, from recordings of the real
 * model, with the tools server's stand-in.
 */
@SpringBootTest(properties = { "nimbus.replay.port=18261", "nimbus.replay.max-delay-ms=0" })
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TrailAnswersTheBoardTest {

    static final ContractStandIn TOOLS = ContractStandIn.start();

    @DynamicPropertySource
    static void theToolsServerIsTheStandIn(DynamicPropertyRegistry properties) {
        properties.add("nimbus.tools.url", TOOLS::url);
    }

    @Autowired
    CreditController credits;

    @Autowired
    CreditSettings settings;

    @Autowired
    JdbcClient jdbc;

    String reference;

    Story story;

    @BeforeAll
    void oneCreditIsAskedForApprovedWrittenAndAnswered() {
        this.jdbc.sql("DELETE FROM asst_credit_audit").update();
        this.jdbc.sql("DELETE FROM asst_credit").update();
        this.reference = this.credits.ask(new Request(1042, CreditFlowTest.ROAMING)).getBody().reference();
        this.credits.decide(this.reference, new Decision(true, null, null), CreditFlowTest.adviser("asha.k"));
        this.story = this.credits.story(this.reference).getBody();
    }

    @AfterAll
    void stopStandIn() {
        TOOLS.close();
    }

    JsonNode detailOf(String event) {
        return this.story.trail().stream().filter(entry -> entry.event().equals(event)).map(entry -> Credits.JSON.readTree(entry.detail()))
            .findFirst().orElseThrow(() -> new AssertionError("the trail has no " + event + " entry"));
    }

    @Test
    void theCustomerWasAnsweredTheRunIsGoneAndTheTrailIsWhole() {
        assertThat(this.story.credit().status()).isEqualTo(Credits.APPLIED);
        assertThat(this.story.credit().answer()).isNotBlank();
        assertThat(this.jdbc.sql("SELECT run FROM asst_credit WHERE id = ?").param(this.reference).query(String.class).single()).isEmpty();
        assertThat(this.story.trail()).extracting(CreditAudit.Entry::event).containsExactly("PROPOSED", "DECIDED", "APPLIED", "ANSWERED");
        assertThat(this.story.chain()).isEqualTo("intact");
    }

    @Test
    void whoAskedAndWhatDidTheyWrite() {
        assertThat(detailOf("PROPOSED").path("customerId").asInt()).isEqualTo(1042);
        assertThat(detailOf("PROPOSED").path("request").asString()).isEqualTo(CreditFlowTest.ROAMING);
    }

    @Test
    void whatDidTheModelLookAtBeforeItProposed() {
        JsonNode lookedAt = detailOf("PROPOSED").path("lookedAt");
        assertThat(lookedAt.isArray()).as("the PROPOSED entry lists what the model looked at").isTrue();
        assertThat(lookedAt).hasSize(1);
        assertThat(lookedAt.get(0).path("tool").asString()).isEqualTo("recentBills");
        assertThat(lookedAt.get(0).path("arguments").path("count").asInt()).isEqualTo(1);
        // What the tool returned, as the model was given it: the bill with the roaming pack on it.
        assertThat(lookedAt.get(0).path("result").asString()).contains("90311", "ROAM");
    }

    @Test
    void whatProposedItWhichModelWhichInstructionsWhichTools() {
        JsonNode madeWith = detailOf("PROPOSED").path("madeWith");
        assertThat(madeWith.path("modelAskedFor").asString()).as("the model asked for").isEqualTo("gpt-6-luna");
        assertThat(madeWith.path("instructions").asString()).as("the instructions, by fingerprint").isEqualTo(MadeWith.fingerprint(CreditAgent.INSTRUCTIONS));
        assertThat(madeWith.path("toolPins").path("proposeCredit").asString()).isEqualTo(this.settings.pins().get("proposeCredit"));
        assertThat(madeWith.path("toolPins").path("recentBills").asString()).isEqualTo(this.settings.pins().get("recentBills"));
        assertThat(madeWith.path("toolPins").has("applyCredit")).isFalse();
    }

    @Test
    void whatDidThePersonSeeAndWhoDecided() {
        JsonNode proposed = detailOf("PROPOSED");
        assertThat(proposed.path("checkedAgainstBilling").path("billId").asInt()).isEqualTo(90311);
        assertThat(proposed.path("checkedAgainstBilling").path("amount").decimalValue()).isEqualByComparingTo("399");
        CreditAudit.Entry decided = this.story.trail().get(1);
        assertThat(decided.actor()).isEqualTo("asha.k");
        assertThat(Credits.JSON.readTree(decided.detail()).path("identity").asString()).contains("token", "credits:decide");
    }

    @Test
    void whatWasWrittenAndUnderWhichName() {
        JsonNode applied = detailOf("APPLIED");
        assertThat(applied.path("amount").decimalValue()).isEqualByComparingTo("399");
        assertThat(applied.path("referenceSentToBilling").asString()).isEqualTo(this.reference);
    }

    @Test
    void whatWasTheCustomerToldAndWhatWroteIt() {
        JsonNode answered = detailOf("ANSWERED");
        assertThat(answered.path("answer").asString()).isEqualTo(this.story.credit().answer());
        assertThat(answered.path("writtenBy").asString()).isEqualTo("the model, and checked");
        assertThat(answered.path("madeWith").path("modelAskedFor").asString()).isEqualTo("gpt-6-luna");
    }

}
