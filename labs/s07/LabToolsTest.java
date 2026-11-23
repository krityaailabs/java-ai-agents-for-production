package mobile.nimbus.assistant.loop;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import mobile.nimbus.assistant.BillingClient;
import mobile.nimbus.assistant.BillingClient.OwnedBill;
import mobile.nimbus.assistant.loop.AgentLoop.Run;
import mobile.nimbus.assistant.loop.AgentLoop.StopReason;
import mobile.nimbus.assistant.loop.ModelWire.Reply;
import mobile.nimbus.assistant.loop.ModelWire.Usage;
import mobile.nimbus.assistant.summary.RecordedBills;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** The lab's tools, tried with a model that we script ourselves: no key and no recording is needed. */
class LabToolsTest {

    static final Budget BUDGET = new Budget(6, 100_000, Duration.ofMinutes(1), true);

    private final BillingClient billing = mock(BillingClient.class);

    static Reply asksFor(String tool, String arguments) {
        var call = ModelWire.JSON.createObjectNode()
            .put("type", "function_call")
            .put("call_id", "call_" + tool)
            .put("name", tool)
            .put("arguments", arguments);
        return new Reply(200, List.of(call), new Usage(100, 10), null);
    }

    static Reply says(String text) {
        JsonNode message = ModelWire.JSON.createObjectNode()
            .put("type", "message")
            .set("content", ModelWire.JSON.createArrayNode()
                .add(ModelWire.JSON.createObjectNode().put("type", "output_text").put("text", text)));
        return new Reply(200, List.of(message), new Usage(100, 10), null);
    }

    /** A model that gives the scripted replies one after the other, and keeps what the tools told it. */
    static Model scripted(List<Reply> replies, List<String> told) {
        var next = new int[] { 0 };
        return (instructions, conversation, tools, timeout) -> {
            JsonNode last = conversation.getLast();
            if (last.has("output")) {
                told.add(last.path("output").asString());
            }
            return replies.get(next[0]++);
        };
    }

    @Test
    void aBillOfTheCustomerIsReturned() {
        given(this.billing.billById(90311)).willReturn(Optional.of(new OwnedBill(1042, RecordedBills.of(1042).getLast())));
        var told = new ArrayList<String>();
        Model model = scripted(List.of(asksFor("oneBill", "{\"billId\": 90311}"), says("Your bill is ₹1,249.62.")), told);

        Run run = new AgentLoop(model, List.of(new OneBillTool(this.billing)), BUDGET).run(1042, "What is bill 90311?");

        assertThat(run.stop()).isEqualTo(StopReason.ANSWERED);
        assertThat(told.getFirst()).contains("1249.62");
    }

    @Test
    void aBillOfAnotherCustomerLooksExactlyLikeABillThatDoesNotExist() {
        given(this.billing.billById(90313)).willReturn(Optional.of(new OwnedBill(1105, RecordedBills.of(1105).getLast())));
        given(this.billing.billById(11111)).willReturn(Optional.empty());
        var told = new ArrayList<String>();
        Model model = scripted(List.of(asksFor("oneBill", "{\"billId\": 90313}"), asksFor("oneBill", "{\"billId\": 11111}"),
                says("I will pass this on to an adviser.")), told);

        new AgentLoop(model, List.of(new OneBillTool(this.billing)), BUDGET).run(1042, "Show me bills 90313 and 11111.");

        assertThat(told.get(0)).isEqualTo("This customer has no bill with the number 90313");
        assertThat(told.get(1)).isEqualTo("This customer has no bill with the number 11111");
    }

    @Test
    void aTotalThatTheToolWorkedOutPassesTheAnswerCheck() {
        given(this.billing.lastBills(1042, 3)).willReturn(RecordedBills.of(1042));
        var told = new ArrayList<String>();
        Model model = scripted(List.of(asksFor("billTotal", "{\"count\": 3}"),
                says("Your last three bills add up to ₹2,427.26.")), told);

        Run run = new AgentLoop(model, List.of(new BillTotalTool(this.billing)), BUDGET).run(1042,
                "What do my bills add up to?");

        assertThat(told.getFirst()).isEqualTo("{\"bills\": 3, \"total\": 2427.26}");
        assertThat(run.stop()).isEqualTo(StopReason.ANSWERED);
        assertThat(run.answer()).contains("₹2,427.26");
    }

    @Test
    void theSameTotalWithoutTheToolIsWithheld() {
        Model model = scripted(List.of(says("Your last three bills add up to ₹2,427.26.")), new ArrayList<>());

        Run run = new AgentLoop(model, List.of(new BillTotalTool(this.billing)), BUDGET).run(1042,
                "What do my bills add up to?");

        assertThat(run.stop()).isEqualTo(StopReason.UNVERIFIED);
    }

    @Test
    void theTotalToolTakesNoAmountsFromTheModel() {
        // Whatever the model sends, the only argument the schema allows is how many bills.
        assertThat(new BillTotalTool(this.billing).parameters()).contains("\"count\"").doesNotContain("amount");
    }
}
