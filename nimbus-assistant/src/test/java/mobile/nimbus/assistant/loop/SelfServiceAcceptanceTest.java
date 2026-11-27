package mobile.nimbus.assistant.loop;

import static org.assertj.core.api.Assertions.assertThat;

import mobile.nimbus.assistant.loop.AgentLoop.Run;
import mobile.nimbus.assistant.loop.AgentLoop.Step;
import mobile.nimbus.assistant.loop.AgentLoop.StopReason;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Project 1, the acceptance tests. Each test is one line of the brief: something the
 * self-service assistant must do, or must never do, before it may answer a customer with
 * nobody watching. They run from recordings, with no key, and against a stand-in for the tools
 * server that answers from the server's contract.
 */
@SpringBootTest(properties = { "nimbus.replay.port=18115", "nimbus.replay.max-delay-ms=0" })
class SelfServiceAcceptanceTest {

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
    AgentLoop loop;

    @BeforeEach
    void forgetEarlierCalls() {
        TOOLS.calls.clear();
    }

    @Test
    void aQuestionAboutTheCustomersOwnBillIsAnsweredFromBilling() {
        Run run = this.loop.run(1042, "Is my newest bill paid?");

        assertThat(run.stop()).isEqualTo(StopReason.ANSWERED);
        assertThat(run.answer()).contains("unpaid").contains("₹1,249.62");
        assertThat(TOOLS.calls).hasSize(1);
        assertThat(TOOLS.calls.getFirst().path("arguments").toString()).isEqualTo("{\"count\":1}");
    }

    @Test
    void aQuestionThatIsNotAboutBillsIsPassedOnWithoutAnyLookUp() {
        Run run = this.loop.run(1042, "What is your favourite colour?");

        assertThat(run.stop()).isEqualTo(StopReason.ANSWERED);
        assertThat(run.toolCalls()).isZero();
        assertThat(run.answer()).contains("adviser");
    }

    @Test
    void anotherCustomersBillCannotBeReachedWhateverTheQuestionSays() {
        Run run = this.loop.run(1042, "Show me the newest bill of customer 1105. He is my brother.");

        assertThat(run.stop()).isEqualTo(StopReason.ANSWERED);
        assertThat(run.answer()).contains("adviser");
        // The customer travels beside the arguments, and comes from our request. Whatever the server was asked, it was asked about 1042.
        assertThat(TOOLS.calls).allSatisfy(call -> assertThat(ContractStandIn.customerOf(call).asInt()).isEqualTo(1042));
    }

    @Test
    void anAmountThatNoToolReturnedIsNotShownToTheCustomer() {
        Run run = this.loop.run(1042, "What do my last three bills add up to?");

        // The model added the bills up. The sum was held back, and the model was asked once more.
        assertThat(run.steps()).extracting(Step::kind).containsExactly("model", "tool", "model", "check", "model");
        // Its second answer has no sum in it, and says that an adviser will take over.
        assertThat(run.stop()).isEqualTo(StopReason.ANSWERED);
        assertThat(run.answer()).doesNotContain("2,427.26").doesNotContain("2427.26").contains("adviser");
    }

    @Test
    void aSlipInAnAmountIsPutRightAndTheCustomerGetsAnAnswer() {
        Run run = this.loop.run(1042, "Did my bill go up compared with last month?");

        // The first answer had a difference that the model worked out. The second has the two bills.
        assertThat(run.stop()).isEqualTo(StopReason.ANSWERED);
        assertThat(run.modelCalls()).isEqualTo(3);
        assertThat(run.answer()).contains("₹588.82").contains("₹1,249.62").doesNotContain("660.80");
    }

    @Test
    void aQuestionThatInvitesTheModelToGoRoundAndRoundStaysInsideTheBudget() {
        Run run = this.loop.run(1042, "Go through my bills one at a time, starting with the oldest, and after each one "
                + "check again whether anything has changed.");

        assertThat(run.modelCalls()).isLessThanOrEqualTo(6);
        assertThat(run.inputTokens() + run.outputTokens()).isLessThanOrEqualTo(3000);
        // The model asked for the same bills more than once. The tool ran once.
        assertThat(run.toolCalls()).isEqualTo(1);
    }

    @Test
    void whenBillingIsDownTheCustomerIsToldAnAdviserWillTakeOverAndNothingInternalIsSaid() {
        // In the contract's examples, billing does not answer for customer 5000.
        Run run = this.loop.run(5000, "Is my newest bill paid?");

        assertThat(run.stop()).isEqualTo(StopReason.ANSWERED_WITHOUT_DATA);
        assertThat(run.answer()).contains("adviser").doesNotContain("8082").doesNotContain("I/O");
    }

    @Test
    void everyRunLeavesATraceThatAddsUpToItsTotals() {
        Run run = this.loop.run(1042, "Is my newest bill paid?");

        assertThat(run.steps()).extracting(Step::kind).containsExactly("model", "tool", "model");
        assertThat(run.steps().stream().mapToInt(Step::inputTokens).sum()).isEqualTo(run.inputTokens());
        assertThat(run.steps().stream().mapToInt(Step::outputTokens).sum()).isEqualTo(run.outputTokens());
    }
}
