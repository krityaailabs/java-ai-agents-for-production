package mobile.nimbus.assistant.credit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import mobile.nimbus.assistant.access.AccessTokens;
import mobile.nimbus.assistant.assist.ToolRefusal;
import mobile.nimbus.assistant.credit.Credits.Credit;
import mobile.nimbus.assistant.loop.ContractStandIn;
import mobile.nimbus.assistant.loop.McpWire;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * What follows from a decision, with a model that the test plays, a tools server that answers
 * from the contract, and a writer that the test can make fail.
 */
class CreditDeskTest {

    final ContractStandIn server = ContractStandIn.start();

    final Played played = new Played();

    final Credits credits = new Credits(TestDatabase.client(), Duration.ofHours(72));

    /** Every credit that reached the writer. */
    final List<Credit> written = new ArrayList<>();

    CreditWriter writer = this.written::add;

    final CreditAgent agent = new CreditAgent(this.played.model,
            new McpWire(this.server.url(), Duration.ofSeconds(2),
                    new AccessTokens("a-test-host", "not-used", "bills:read", "http://localhost:9000")),
            new CreditSettings(List.of("recentBills", "proposeCredit"), List.of("proposeCredit"),
                    Map.of("recentBills", ContractStandIn.pinOf("recentBills"), "proposeCredit", ContractStandIn.pinOf("proposeCredit")),
                    6, 6000, Duration.ofSeconds(20)),
            this.credits);

    final CreditDesk desk = new CreditDesk(this.credits, credit -> this.writer.write(credit), this.agent);

    @AfterEach
    void stopServer() {
        this.server.close();
    }

    /** A request that has got as far as a proposal that waits. */
    String proposed(String arguments) {
        this.played.looksAndProposes(arguments);
        String reference = this.agent.handle(1042, "Take the roaming pack off my bill. I did not travel.", event -> {
        }).reference();
        assertThat(reference).isNotNull();
        return reference;
    }

    @Test
    void anApprovedCreditIsWrittenAsItWasCheckedAndTheModelIsToldAndTheCustomerAnswered() {
        String reference = proposed(Played.ROAMING);
        this.credits.decide(reference, true, "asha.k", null, Instant.now());
        this.played.replies.add(Played.words("Your credit of ₹399.00 has been approved. It will show on your next bill."));

        Credit after = this.desk.settle(reference);

        assertThat(after.status()).isEqualTo(Credits.APPLIED);
        assertThat(after.answer()).isEqualTo("Your credit of ₹399.00 has been approved. It will show on your next bill.");
        // What was written is the row: the charge as billing had it when the proposal was checked, and who said yes.
        assertThat(this.written).hasSize(1);
        assertThat(this.written.getFirst().amount()).isEqualTo(new BigDecimal("399.00"));
        assertThat(this.written.getFirst().chargeCode()).isEqualTo("ROAM");
        assertThat(this.written.getFirst().decidedBy()).isEqualTo("asha.k");
        assertThat(this.written.getFirst().reason()).isEqualTo("The customer did not travel and did not use the roaming pack.");
        // The model was called a third time, and the last thing in its conversation is the decision, under the id of its own call.
        assertThat(this.played.sent).hasSize(3);
        assertThat(this.played.sent.getLast().getLast().path("call_id").asString()).isEqualTo("call_2");
        JsonNode told = this.played.toldLast();
        assertThat(told.path("decision").asString()).isEqualTo("APPROVED");
        assertThat(told.path("applied").asBoolean()).isTrue();
        assertThat(told.path("amount").decimalValue()).isEqualByComparingTo("399.00");
        // Nobody's name goes to the model, and with it to the provider.
        assertThat(told.toString()).doesNotContain("asha");
    }

    @Test
    void aDeclinedProposalWritesNothingAndTheModelGetsTheAdvisersWords() {
        String reference = proposed(Played.ROAMING);
        this.credits.decide(reference, false, "asha.k", "The pack was used in Dubai from 12 to 14 October.", Instant.now());
        this.played.replies.add(Played.words("An adviser checked and found that the pack was used in Dubai from 12 to 14 October, so it stays on the bill."));

        Credit after = this.desk.settle(reference);

        assertThat(after.status()).isEqualTo(Credits.REJECTED);
        assertThat(this.written).isEmpty();
        assertThat(this.played.toldLast().path("decision").asString()).isEqualTo("DECLINED");
        assertThat(this.played.toldLast().path("note").asString()).contains("The pack was used in Dubai from 12 to 14 October.");
        assertThat(after.answer()).contains("Dubai");
    }

    @Test
    void aCreditForPartOfAChargeIsAnAmountThatTheAnswerMayRepeat() {
        String reference = proposed(Played.PART);
        this.credits.decide(reference, true, "asha.k", null, Instant.now());
        // 100 is in no bill. It is in the decision, and the decision is a tool result like any other.
        this.played.replies.add(Played.words("Your credit of ₹100.00 has been approved."));

        Credit after = this.desk.settle(reference);

        assertThat(after.answer()).isEqualTo("Your credit of ₹100.00 has been approved.");
    }

    @Test
    void whenTheToolsServerSaysNoAfterAPersonSaidYesNothingIsWrittenAndTheCustomerIsNotToldThatItWas() {
        String reference = proposed(Played.ROAMING);
        this.credits.decide(reference, true, "asha.k", null, Instant.now());
        this.writer = credit -> {
            throw new ToolRefusal("This customer has no bill with id 90311");
        };

        Credit after = this.desk.settle(reference);

        assertThat(after.status()).isEqualTo(Credits.REFUSED);
        assertThat(after.appliedNote()).isEqualTo("This customer has no bill with id 90311");
        // This outcome is told in our own words. The model is not asked: two model calls before the wait, and none after.
        assertThat(this.played.sent).hasSize(2);
        assertThat(after.answer()).isEqualTo("An adviser approved a credit of ₹399.00 for the charge "
                + "\"International roaming pack, 7 days\" on bill 90311, but it could not be applied. An adviser will get back to you.");
    }

    @Test
    void whenNoAnswerComesFromBillingTheProposalStaysApprovedAndNothingIsSaidToTheModelOrTheCustomer() {
        String reference = proposed(Played.ROAMING);
        this.credits.decide(reference, true, "asha.k", null, Instant.now());
        this.writer = credit -> {
            throw new IllegalStateException("The tools server did not answer");
        };

        assertThatThrownBy(() -> this.desk.settle(reference)).isInstanceOf(CreditDesk.NotYetApplied.class);

        Credit after = this.credits.find(reference).orElseThrow();
        assertThat(after.status()).isEqualTo(Credits.APPROVED);
        assertThat(after.answer()).isNull();
        assertThat(this.played.sent).hasSize(2);
        // The customer, asking meanwhile, reads a sentence of ours that claims nothing.
        assertThat(Credits.sentence(after)).contains("approved", "It is being applied").doesNotContain("has not been");
    }

    @Test
    void whatWasLeftUndoneIsDoneWhenSomebodyAsksAgain() {
        String reference = proposed(Played.ROAMING);
        this.credits.decide(reference, true, "asha.k", null, Instant.now());
        this.writer = credit -> {
            throw new IllegalStateException("The tools server did not answer");
        };
        assertThatThrownBy(() -> this.desk.settle(reference)).isInstanceOf(CreditDesk.NotYetApplied.class);

        this.writer = this.written::add;
        this.played.replies.add(Played.words("Your credit of ₹399.00 has been approved."));
        Credit after = this.desk.settle(reference);

        assertThat(after.status()).isEqualTo(Credits.APPLIED);
        assertThat(after.answer()).isEqualTo("Your credit of ₹399.00 has been approved.");
    }

    @Test
    void whenTheModelCannotAnswerAfterACreditWasWrittenTheCustomerGetsOurSentenceAndNeverAHandOver() {
        String reference = proposed(Played.ROAMING);
        this.credits.decide(reference, true, "asha.k", null, Instant.now());
        this.played.replies.add(Played.fails());

        Credit after = this.desk.settle(reference);

        assertThat(after.status()).isEqualTo(Credits.APPLIED);
        assertThat(after.answer()).isEqualTo("An adviser has approved a credit of ₹399.00 for the charge "
                + "\"International roaming pack, 7 days\" on bill 90311. It will show on your next bill.");
        assertThat(after.answer()).doesNotContain("could not finish");
    }

    @Test
    void anAnswerWithAnAmountThatNobodyReturnedIsNotShownAfterADecisionEither() {
        String reference = proposed(Played.ROAMING);
        this.credits.decide(reference, true, "asha.k", null, Instant.now());
        // The model works out what is left to pay, twice. No tool returned that number.
        this.played.replies.add(Played.words("Your credit of ₹399.00 is approved, so you now owe ₹850.62."));
        this.played.replies.add(Played.words("Your credit of ₹399.00 is approved, and ₹850.62 remains."));

        Credit after = this.desk.settle(reference);

        assertThat(after.answer()).doesNotContain("850.62").contains("It will show on your next bill.");
    }

    @Test
    void settlingAgainAfterEverythingIsDoneDoesNothing() {
        String reference = proposed(Played.ROAMING);
        this.credits.decide(reference, true, "asha.k", null, Instant.now());
        this.played.replies.add(Played.words("Your credit of ₹399.00 has been approved."));
        this.desk.settle(reference);

        Credit again = this.desk.settle(reference);

        assertThat(again.answer()).isEqualTo("Your credit of ₹399.00 has been approved.");
        assertThat(this.written).hasSize(1);
        assertThat(this.played.sent).hasSize(3);
        // The conversation is gone from the row. What was decided, and what the customer was told, stays.
        assertThat(this.credits.runOf(reference)).contains("");
    }

    @Test
    void aSecondProposalAfterTheDecisionIsNotKeptAndTheRunStillEndsWithAnAnswer() {
        String reference = proposed(Played.ROAMING);
        this.credits.decide(reference, true, "asha.k", null, Instant.now());
        // Told that its credit was approved, the model proposes another one. This request has had its one proposal.
        this.played.replies.add(Played.asks("call_3", "proposeCredit", Played.PART));
        this.played.replies.add(Played.words("Your credit of ₹399.00 has been approved. For anything else, please ask again."));

        Credit after = this.desk.settle(reference);

        assertThat(after.answer()).startsWith("Your credit of ₹399.00 has been approved.");
        assertThat(this.played.sent).hasSize(4);
        JsonNode last = this.played.sent.getLast().getLast();
        assertThat(last.path("call_id").asString()).isEqualTo("call_3");
        assertThat(last.path("output").asString()).startsWith("One proposal can go to a person");
        // Nothing waits a second time, and nothing was written a second time.
        assertThat(this.credits.waiting()).isEmpty();
        assertThat(this.written).hasSize(1);
    }

    @Test
    void aProposalThatStillWaitsIsLeftAlone() {
        String reference = proposed(Played.ROAMING);

        Credit after = this.desk.settle(reference);

        assertThat(after.status()).isEqualTo(Credits.WAITING);
        assertThat(this.written).isEmpty();
        assertThat(this.played.sent).hasSize(2);
    }

}
