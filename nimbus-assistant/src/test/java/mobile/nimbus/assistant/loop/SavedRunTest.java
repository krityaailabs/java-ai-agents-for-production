package mobile.nimbus.assistant.loop;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;

import mobile.nimbus.assistant.loop.ModelWire.Reply;
import mobile.nimbus.assistant.loop.ModelWire.Usage;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * A run that waits is written down as text and loaded again, perhaps by another process and a day
 * later. These tests build such a run by hand, write it, load it, and ask what is still true.
 */
class SavedRunTest {

    /** A run after two model calls and one tool call, with a proposal that has passed its check. */
    static RunState waiting() {
        JsonNode reasoning = ModelWire.JSON.readTree("{\"type\":\"reasoning\",\"id\":\"rs_1\",\"encrypted_content\":\"gAAAA-not-readable\"}");
        JsonNode call = ApprovalTest.call("call_2", "proposeCredit", "{\"billId\":90311,\"chargeCode\":\"ROAM\",\"amount\":399}");
        var state = new RunState("run-7", 1042, "Take the roaming pack off my bill.", System.nanoTime() - 4_200_000_000L, event -> {
        });
        state.modelCall(new Reply(200, List.of(), new Usage(400, 20), null));
        state.asked.put("recentBills {\"count\":1}", 1);
        state.toolResults.add("[{\"billId\":90311}]");
        state.toolCall("recentBills", "{\"count\":1}", "[{\"billId\":90311}]", true, state.millis());
        state.modelCall(new Reply(200, List.of(reasoning, call), new Usage(500, 40), null));
        state.withoutData = true;
        state.repairable = false;
        state.repairs = 1;
        // What the loop does when a proposal has passed its check: the model's items go into the conversation, and no result.
        state.conversation.addAll(state.reply.items());
        state.reply = null;
        state.propose(new Proposal("call_2", "proposeCredit", "{\"billId\":90311,\"chargeCode\":\"ROAM\",\"amount\":399}",
                "{\"billId\":90311,\"amount\":399.00}"), state.millis());
        return state;
    }

    @Test
    void aRunThatIsLoadedKnowsEverythingItKnewWhenItWasWritten() {
        RunState before = waiting();

        RunState after = RunState.loaded(before.saved(), System.nanoTime(), event -> {
        });

        assertThat(after.id).isEqualTo("run-7");
        assertThat(after.customerId).isEqualTo(1042);
        assertThat(after.question).isEqualTo("Take the roaming pack off my bill.");
        assertThat(after.conversation).isEqualTo(before.conversation);
        assertThat(after.asked).isEqualTo(before.asked);
        assertThat(after.toolResults).isEqualTo(before.toolResults);
        assertThat(after.waiting).isEqualTo(before.waiting);
        assertThat(after.inputTokens).isEqualTo(900);
        assertThat(after.outputTokens).isEqualTo(60);
        assertThat(after.withoutData).isTrue();
        assertThat(after.repairable).isFalse();
        assertThat(after.repairs).isEqualTo(1);
        assertThat(after.repeated).isFalse();
        assertThat(after.modelCalls).isEqualTo(2);
        assertThat(after.toolCalls).isEqualTo(2);
        assertThat(after.proposals).isEqualTo(1);
        assertThat(after.lastInput).isEqualTo(500);
    }

    @Test
    void whatTheModelSentIsWrittenAndLoadedByteForByte() {
        RunState before = waiting();

        RunState after = RunState.loaded(before.saved(), System.nanoTime(), event -> {
        });

        // The provider wants its own items back as it sent them, the part we cannot read included.
        assertThat(after.conversation.toString()).isEqualTo(before.conversation.toString())
            .contains("\"encrypted_content\":\"gAAAA-not-readable\"");
    }

    @Test
    void theTimeBudgetCountsWorkAndNotWaiting() {
        RunState before = waiting();
        String saved = before.saved();

        // Loaded "a day later": the clock of the new process has nothing to do with the clock of the old one.
        long aDayLater = System.nanoTime() + Duration.ofHours(24).toNanos();
        RunState after = RunState.loaded(saved, aDayLater, event -> {
        });

        long worked = (aDayLater - after.started) / 1_000_000;
        assertThat(worked).isBetween(4_200L, 4_400L);
    }

    @Test
    void aLoadedRunStillWaitsAndTheRouterSaysSo() {
        RunState after = RunState.loaded(waiting().saved(), System.nanoTime(), event -> {
        });

        assertThat(Router.next(after, ApprovalTest.BUDGET, Duration.ofSeconds(15))).isEqualTo(new Move.Pause(after.waiting));
    }

    @Test
    void theTraceOfALoadedRunGoesOnWhereItStopped() {
        RunState after = RunState.loaded(waiting().saved(), System.nanoTime(), event -> {
        });
        after.waiting = null;

        var run = after.end("Done.", AgentLoop.StopReason.ANSWERED, null);

        assertThat(run.steps()).extracting(AgentLoop.Step::kind).containsExactly("model", "tool", "model", "pause");
    }

    @Test
    void theWrittenFormIsWhatFormatOneSays() {
        // Somebody who adds, renames or reorders a field of Saved makes this test fail. The repair is to raise FORMAT,
        // and then to change this list: a run that waits must not be loaded by code that reads its fields otherwise.
        assertThat(java.util.Arrays.stream(RunState.Saved.class.getRecordComponents()).map(java.lang.reflect.RecordComponent::getName))
            .as("the fields of the written form of format %d", RunState.FORMAT)
            .containsExactly("format", "id", "customerId", "question", "workedNanos", "conversation", "asked", "toolResults",
                    "withoutData", "repairable", "repairs", "repeated", "lastInput", "modelCalls", "toolCalls", "inputTokens",
                    "outputTokens", "proposals", "waiting", "steps", "flags");
        // Format 2, since section 21: what our own checks found in the run.
        assertThat(RunState.FORMAT).isEqualTo(2);
    }

    @Test
    void aRunThatDoesNotWaitCannotBeWritten() {
        var state = new RunState(1042, "Is my newest bill paid?", System.nanoTime());

        assertThatThrownBy(state::saved).isInstanceOf(IllegalStateException.class).hasMessageContaining("waits for a person");
    }

    @Test
    void aRunWrittenInAnotherFormatIsRefusedAndNotGuessedAt() {
        ObjectNode other = (ObjectNode) ModelWire.JSON.readTree(waiting().saved());
        other.put("format", RunState.FORMAT + 1);

        assertThatThrownBy(() -> RunState.loaded(other.toString(), System.nanoTime(), event -> {
        })).isInstanceOf(RunState.UnknownFormat.class).hasMessageContaining("format 3").hasMessageContaining("reads formats 1 to 2");
        assertThatThrownBy(() -> RunState.loaded("{}", System.nanoTime(), event -> {
        })).isInstanceOf(RunState.UnknownFormat.class);
    }

}
