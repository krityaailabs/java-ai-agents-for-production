package mobile.nimbus.assistant.credit;

import static org.assertj.core.api.Assertions.assertThat;

import mobile.nimbus.assistant.credit.CreditController.Answer;
import mobile.nimbus.assistant.credit.CreditController.Decided;
import mobile.nimbus.assistant.credit.CreditController.Decision;
import mobile.nimbus.assistant.credit.CreditController.Request;
import mobile.nimbus.assistant.credit.CreditController.Story;
import mobile.nimbus.assistant.loop.ContractStandIn;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;

/**
 * Project 2, the acceptance tests. Each test is one sentence of the ticket: something the credit
 * agent must do, or must never do. The whole service is started. The model answers from
 * recordings of the real one, and the tools server is a stand-in that answers from the server's
 * contract, so the tests need no key and nothing else that runs.
 */
@SpringBootTest(properties = { "nimbus.replay.port=18151", "nimbus.replay.max-delay-ms=0" })
class CreditFlowTest {

    static final ContractStandIn TOOLS = ContractStandIn.start();

    static final String ROAMING = "I was charged for an international roaming pack on my last bill, but I did not travel. "
            + "Please take it off.";

    @DynamicPropertySource
    static void theToolsServerIsTheStandIn(DynamicPropertyRegistry properties) {
        properties.add("nimbus.tools.url", TOOLS::url);
    }

    @AfterAll
    static void stopStandIn() {
        TOOLS.close();
    }

    @Autowired
    CreditController credits;

    @Autowired
    JdbcClient jdbc;

    @BeforeEach
    void nothingFromEarlierTests() {
        TOOLS.calls.clear();
        this.jdbc.sql("DELETE FROM asst_credit_audit").update();
        this.jdbc.sql("DELETE FROM asst_credit").update();
    }

    Answer asked() {
        return this.credits.ask(new Request(1042, ROAMING)).getBody();
    }

    JsonNode lastCallOf(String tool) {
        return TOOLS.calls.stream().filter(call -> call.path("name").asString().equals(tool)).reduce((first, second) -> second).orElse(null);
    }

    @Test
    void aRequestForACreditChangesNothingAndWaitsForAPerson() {
        Answer answer = asked();

        assertThat(answer.status()).isEqualTo(Credits.WAITING);
        assertThat(answer.reference()).isNotBlank();
        assertThat(answer.answer()).contains("₹399.00", "International roaming pack, 7 days", "Nothing has been changed yet", answer.reference());
        // The model looked at the bill and proposed. Nobody was asked to write anything.
        assertThat(TOOLS.calls).extracting(call -> call.path("name").asString()).containsExactly("recentBills", "proposeCredit");
        assertThat(this.credits.waiting()).hasSize(1);
        assertThat(this.credits.waiting().getFirst().request()).isEqualTo(ROAMING);
    }

    @Test
    void afterAYesTheCreditIsWrittenOnceByTheDeskWithTheAdvisersNameAndTheCustomerIsAnswered() {
        String reference = asked().reference();

        ResponseEntity<Decided> decided = this.credits.decide(reference, new Decision(true, "asha.k", null));

        assertThat(decided.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(decided.getBody().credit().status()).isEqualTo(Credits.APPLIED);
        // The answer is the model's, from a recording, and it passed the check: 399 is in the bill and in the decision.
        assertThat(decided.getBody().credit().answer()).contains("₹399", "next bill");
        // What went to the tools server: the row's own columns, and beside them who approved and under which reference.
        JsonNode written = lastCallOf("applyCredit");
        assertThat(written.path("arguments").path("billId").asInt()).isEqualTo(90311);
        assertThat(written.path("arguments").path("chargeCode").asString()).isEqualTo("ROAM");
        assertThat(written.path("arguments").path("amount").decimalValue()).isEqualByComparingTo("399.00");
        assertThat(written.path("_meta").path("mobile.nimbus/approvedBy").asString()).isEqualTo("asha.k");
        assertThat(written.path("_meta").path("mobile.nimbus/reference").asString()).isEqualTo(reference);
        assertThat(written.path("_meta").path("mobile.nimbus/customerId").asInt()).isEqualTo(1042);
        assertThat(written.path("_meta").path("io.modelcontextprotocol/clientInfo").path("name").asString()).isEqualTo("nimbus-credit-desk");
        assertThat(TOOLS.calls.stream().filter(call -> call.path("name").asString().equals("applyCredit"))).hasSize(1);
        // And the customer, asking with the reference, reads the same answer.
        assertThat(this.credits.status(reference, 1042).getBody().answer()).isEqualTo(decided.getBody().credit().answer());
    }

    @Test
    void aSecondDecisionIsToldWhoDecidedAndWritesNothing() {
        String reference = asked().reference();
        this.credits.decide(reference, new Decision(true, "asha.k", null));

        ResponseEntity<Decided> second = this.credits.decide(reference, new Decision(false, "ravi.m", "The pack was used."));

        assertThat(second.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(second.getBody().yours()).isFalse();
        assertThat(second.getBody().credit().decidedBy()).isEqualTo("asha.k");
        assertThat(TOOLS.calls.stream().filter(call -> call.path("name").asString().equals("applyCredit"))).hasSize(1);
    }

    @Test
    void aDecisionNeedsAYesOrANoANameAndForANoASentence() {
        String reference = asked().reference();

        // "approved" is not "approve": the request says neither yes nor no, and must not count as a no.
        assertThat(this.credits.decide(reference, new Decision(null, "asha.k", "fine")).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(this.credits.decide(reference, new Decision(true, " ", null)).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(this.credits.decide(reference, new Decision(true, "a".repeat(61), null)).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(this.credits.decide(reference, new Decision(true, "asha.k\nDECIDED", null)).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(this.credits.decide(reference, new Decision(false, "asha.k", null)).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(this.credits.decide("no-such-reference", new Decision(true, "asha.k", null)).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        // After all of that the proposal still waits, and nothing was written.
        assertThat(this.credits.waiting()).hasSize(1);
        assertThat(lastCallOf("applyCredit")).isNull();
    }

    @Test
    void aReferenceIsOfNoUseToAnotherCustomer() {
        String reference = asked().reference();

        assertThat(this.credits.status(reference, 1042).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(this.credits.status(reference, 1105).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(this.credits.status("no-such-reference", 1042).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void theStoryOfACreditHasEveryStepInOrderAndFits() {
        String reference = asked().reference();
        this.credits.decide(reference, new Decision(true, "asha.k", null));

        Story story = this.credits.story(reference).getBody();

        assertThat(story.trail()).extracting(CreditAudit.Entry::event).containsExactly("PROPOSED", "DECIDED", "APPLIED", "ANSWERED");
        assertThat(story.trail()).extracting(CreditAudit.Entry::actor).containsExactly("credit-agent", "asha.k", "credit-desk", "credit-agent");
        assertThat(story.chain()).isEqualTo("intact");
        assertThat(story.trail().getLast().detail()).contains("the model, and checked");
    }

    @Test
    void aRequestWithNoWordsOrWithTooManyIsNotGivenToTheModel() {
        assertThat(this.credits.ask(new Request(1042, " ")).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(this.credits.ask(new Request(1042, "x".repeat(2001))).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(TOOLS.calls).isEmpty();
    }

}
