package mobile.nimbus.assistant.loop;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import mobile.nimbus.assistant.loop.AgentLoop.Run;
import mobile.nimbus.assistant.loop.AgentLoop.Step;
import mobile.nimbus.assistant.loop.AgentLoop.StopReason;
import mobile.nimbus.assistant.loop.ModelWire.Reply;
import mobile.nimbus.assistant.loop.ModelWire.Usage;
import org.junit.jupiter.api.Test;

/**
 * A run's state is an ordinary object, so a run can be put together by hand, with no model, no
 * tool and no loop, and asked what it adds up to.
 */
class RunStateTest {

    @Test
    void aNewRunHoldsTheQuestionAndNothingElse() {
        var state = new RunState(1042, "Is my newest bill paid?", System.nanoTime());

        assertThat(state.conversation).hasSize(1);
        assertThat(state.conversation.getFirst().path("content").asString()).isEqualTo("Is my newest bill paid?");
        assertThat(state.tokens()).isZero();
    }

    @Test
    void whatARunCostIsTheSumOfItsModelCalls() {
        var state = new RunState(1042, "Is my newest bill paid?", System.nanoTime());

        state.modelCall(new Reply(200, List.of(), new Usage(400, 20), null));
        state.toolCall("recentBills", "{\"count\":1}", "[]", true, state.millis());
        state.modelCall(new Reply(200, List.of(), new Usage(450, 30), null));
        Run run = state.end("It is unpaid.", StopReason.ANSWERED, null);

        assertThat(run.modelCalls()).isEqualTo(2);
        assertThat(run.toolCalls()).isEqualTo(1);
        assertThat(run.inputTokens()).isEqualTo(850);
        assertThat(run.outputTokens()).isEqualTo(50);
        assertThat(run.steps()).extracting(Step::kind).containsExactly("model", "tool", "model");
        // The next call would send everything again: at least the 450 of the last one.
        assertThat(state.lastInput).isEqualTo(450);
    }

    @Test
    void aCallThatWasNotRunIsInTheTraceAndNotInTheCount() {
        var state = new RunState(1042, "Is my newest bill paid?", System.nanoTime());

        state.toolCall("recentBills", "{\"count\":1}", "[]", true, state.millis());
        state.toolCall("recentBills", "{\"count\":1}", AgentLoop.ALREADY_ASKED, false, state.millis());

        Run run = state.end(AgentLoop.HANDED_OVER, StopReason.STEP_BUDGET, null);
        assertThat(run.toolCalls()).isEqualTo(1);
        assertThat(run.steps()).hasSize(2);
    }

}
