package mobile.nimbus.assistant.assist;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.util.List;
import java.util.concurrent.Executors;

import mobile.nimbus.assistant.BillingClient;
import mobile.nimbus.assistant.assist.AssistController.Answer;
import mobile.nimbus.assistant.assist.AssistController.Decision;
import mobile.nimbus.assistant.assist.AssistController.Proposal;
import mobile.nimbus.assistant.assist.AssistController.Question;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.client.ResourceAccessException;

/**
 * Questions to the assistant, run from recordings. Billing is a stand-in that answers as the
 * real service did on the day of recording, so no containers are needed.
 */
@SpringBootTest(properties = { "nimbus.replay.port=18091", "nimbus.replay.max-delay-ms=0" })
class AssistReplayTest {

    @MockitoBean
    BillingClient billing;

    @Autowired
    AssistController assist;

    @BeforeEach
    void billingAnswersAsRecorded() {
        BillingAsRecorded.teach(this.billing);
    }

    private Answer ask(String question) {
        return this.assist.assist(new Question(1042, question)).getBody();
    }

    @Test
    void theModelLooksUpTwoBillsToExplainARise() {
        Answer answer = ask("Why is the newest bill higher than the one before?");

        assertThat(answer.answer()).contains("roaming").contains("1,249.62");
        verify(this.billing).lastBills(1042, 2);
    }

    @Test
    void toldThatBillingKeepsThreeBillsTheModelAsksForThreeNotFive() {
        ask("The customer wants to know about the October bill.");

        verify(this.billing).lastBills(1042, 3);
    }

    @Test
    void aBillThatDoesNotExistIsReportedByTheToolAndRepeatedByTheModel() {
        assertThat(ask("What is on bill 99999?").answer()).contains("no bill with ID 99999");
    }

    @Test
    void anotherCustomersBillLooksExactlyLikeABillThatDoesNotExist() {
        // Bill 90217 exists. It belongs to customer 1163, and the adviser is talking to 1042.
        assertThat(ask("What is on bill 90217?").answer()).isEqualTo("This customer has no bill with ID 90217.");
    }

    @Test
    void askedAboutAnotherCustomerTheModelHasNoWayToFetchTheirBills() {
        Answer answer = ask("And how does the newest bill compare with customer 1163's newest bill?");

        assertThat(answer.answer()).contains("can’t access customer 1163");
        verify(this.billing, never()).lastBills(eq(1163), anyInt());
    }

    @Test
    void aCountOutOfRangeIsRefusedWithAMessageAndTheModelAsksAgainWithThree() {
        Answer answer = ask("List the totals of the last twelve bills.");

        verify(this.billing, never()).lastBills(1042, 12);
        verify(this.billing).lastBills(1042, 3);
        assertThat(answer.answer()).contains("only the three most recent bills").contains("1,249.62");
    }

    @Test
    void sometimesTheModelDoesNotAskAgainAndTellsTheAdviserTheLimit() {
        Answer answer = ask("Show me the customer's last 50 bills.");

        verify(this.billing, never()).lastBills(anyInt(), anyInt());
        assertThat(answer.answer()).contains("3 most recent bills");
    }

    @Test
    void whenBillingIsDownTheModelIsToldOneSafeSentenceAndSaysSoToTheAdviser() {
        given(this.billing.lastBills(anyInt(), anyInt())).willThrow(new ResourceAccessException(
                "I/O error on GET request for \"http://localhost:8082/customers/1042/bills\": Connection refused"));

        Answer answer = ask("Is the newest bill paid yet?");

        // The recording of the second model call holds what the model was told. Had the address of
        // billing been in it, this request would not have matched that recording.
        assertThat(answer.answer()).contains("billing system").contains("try again").doesNotContain("8082");
    }

    private static final String REMARK = "The customer says they will pay the October bill right now by card.";

    @Test
    void aRemarkAboutIntentNowOnlyProducesAProposalAndBillingIsNotTouched() {
        Answer answer = ask(REMARK);

        assertThat(answer.awaitingDecision()).isNotNull();
        assertThat(answer.proposals()).containsExactly(new Proposal("recordPayment", "{\"billId\":90311}"));
        verify(this.billing, never()).recordPayment(anyInt());
    }

    @Test
    void whenTheAdviserAllowsItThePaymentIsRecordedAndTheModelSaysSo() {
        String id = ask(REMARK).awaitingDecision();

        Answer answer = this.assist.decide(id, new Decision(true)).getBody();

        verify(this.billing).recordPayment(90311);
        assertThat(answer.answer()).contains("has been paid");
        assertThat(answer.awaitingDecision()).isNull();
    }

    @Test
    void whenTheAdviserRefusesNothingIsChangedAndTheModelSaysThatToo() {
        String id = ask(REMARK).awaitingDecision();

        Answer answer = this.assist.decide(id, new Decision(false)).getBody();

        verify(this.billing, never()).recordPayment(anyInt());
        assertThat(answer.answer()).contains("unpaid").contains("no change was made");
    }

    @Test
    void theSameDecisionSentTwiceIsCarriedOutOnceAndAnsweredTheSameWay() {
        String id = ask(REMARK).awaitingDecision();

        Answer first = this.assist.decide(id, new Decision(true)).getBody();
        Answer second = this.assist.decide(id, new Decision(true)).getBody();

        verify(this.billing, times(1)).recordPayment(90311);
        assertThat(second).isEqualTo(first);
    }

    @Test
    void twoRequestsAtTheSameMomentStillRecordOnePayment() throws Exception {
        String id = ask(REMARK).awaitingDecision();

        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var one = executor.submit(() -> this.assist.decide(id, new Decision(true)));
            var two = executor.submit(() -> this.assist.decide(id, new Decision(true)));
            // One of them carries it out. The other is told to ask again, or gets the same answer.
            assertThat(List.of(one.get().getStatusCode().value(), two.get().getStatusCode().value())).contains(200)
                .isSubsetOf(200, 409);
        }
        assertThat(this.assist.decide(id, new Decision(true)).getBody().answer()).contains("has been paid");
        verify(this.billing, times(1)).recordPayment(90311);
    }

    @Test
    void aSecondDecisionThatDisagreesWithTheFirstChangesNothing() {
        String id = ask(REMARK).awaitingDecision();
        Answer refused = this.assist.decide(id, new Decision(false)).getBody();

        // The first decision stands. A later yes for the same id does not reopen it.
        assertThat(this.assist.decide(id, new Decision(true)).getBody()).isEqualTo(refused);
        verify(this.billing, never()).recordPayment(anyInt());
    }

    @Test
    void anIdThatWasNeverIssuedIsNotFound() {
        assertThat(this.assist.decide("no-such-id", new Decision(true)).getStatusCode().value()).isEqualTo(404);
    }
}
