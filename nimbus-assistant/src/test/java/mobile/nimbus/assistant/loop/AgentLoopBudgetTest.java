package mobile.nimbus.assistant.loop;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import mobile.nimbus.assistant.loop.AgentLoop.Run;
import mobile.nimbus.assistant.loop.AgentLoop.StopReason;
import mobile.nimbus.assistant.loop.ModelWire.Reply;
import mobile.nimbus.assistant.loop.ModelWire.Usage;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * The real model stopped by itself in every run I made. A budget is for the day it does not,
 * so these tests use a model that we write ourselves and that behaves as badly as we like.
 */
class AgentLoopBudgetTest {

    /** A tool that always works and counts how often it ran. */
    static class CountingTool implements Tool {

        final AtomicInteger calls = new AtomicInteger();

        @Override
        public String name() {
            return "lookUp";
        }

        @Override
        public String description() {
            return "Looks something up.";
        }

        @Override
        public String parameters() {
            return "{\"type\": \"object\", \"properties\": {}, \"required\": [], \"additionalProperties\": false}";
        }

        @Override
        public String call(JsonNode arguments, int customerId) {
            return "result " + this.calls.incrementAndGet();
        }
    }

    /** One reply in which the model asks for the tool, with arguments that are different every time. */
    static Reply asksForSomethingNew(int n) {
        JsonNode call = ModelWire.JSON.readTree("""
                {"type": "function_call", "call_id": "call_%d", "name": "lookUp", "arguments": "{\\"page\\": %d}"}"""
            .formatted(n, n));
        return new Reply(200, List.of(call), new Usage(100, 10), null);
    }

    @Test
    void aModelThatNeverStopsAskingIsStoppedByTheStepBudget() {
        var tool = new CountingTool();
        var modelCalls = new AtomicInteger();
        Model neverSatisfied = (instructions, conversation, tools) -> asksForSomethingNew(modelCalls.incrementAndGet());

        Run run = new AgentLoop(neverSatisfied, List.of(tool), 4).run(1042, "Anything.");

        assertThat(run.stop()).isEqualTo(StopReason.STEP_BUDGET);
        assertThat(run.answer()).isEqualTo(AgentLoop.HANDED_OVER);
        assertThat(run.modelCalls()).isEqualTo(4);
        assertThat(tool.calls).hasValue(4);
    }

    @Test
    void aModelThatAnswersAtOnceUsesOneStep() {
        JsonNode message = ModelWire.JSON.readTree("""
                {"type": "message", "content": [{"type": "output_text", "text": "Your bill is paid."}]}""");
        Model answersAtOnce = (instructions, conversation, tools) -> new Reply(200, List.of(message), new Usage(50, 5),
                null);

        Run run = new AgentLoop(answersAtOnce, List.of(), 4).run(1042, "Is my bill paid?");

        assertThat(run.stop()).isEqualTo(StopReason.ANSWERED);
        assertThat(run.answer()).isEqualTo("Your bill is paid.");
        assertThat(run.modelCalls()).isEqualTo(1);
    }
}
