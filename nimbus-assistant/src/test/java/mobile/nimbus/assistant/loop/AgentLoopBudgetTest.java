package mobile.nimbus.assistant.loop;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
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

    /** A budget in which only the number of steps is tight. */
    static Budget steps(int maxSteps) {
        return new Budget(maxSteps, 1_000_000, Duration.ofMinutes(1), true);
    }

    /** One reply in which the model asks for the tool, as the provider would send it. */
    static Reply asksForTheTool(int n) {
        JsonNode call = ModelWire.JSON.readTree("""
                {"type": "function_call", "call_id": "call_%d", "name": "lookUp", "arguments": "{}"}""".formatted(n));
        return new Reply(200, List.of(call), new Usage(100, 10), null);
    }

    /** A reply that asks for the tool with arguments that are different every time. */
    static Reply asksForSomethingNew(int n) {
        JsonNode call = ModelWire.JSON.readTree("""
                {"type": "function_call", "call_id": "call_%d", "name": "lookUp", "arguments": "{\\"page\\": %d}"}"""
            .formatted(n, n));
        return new Reply(200, List.of(call), new Usage(100, 10), null);
    }

    @Test
    void aModelThatAsksForTheSameThingAgainAndAgainIsStoppedBeforeTheBudgetIs() {
        var tool = new CountingTool();
        var modelCalls = new AtomicInteger();
        Model stuck = (instructions, conversation, tools, timeout) -> asksForTheTool(modelCalls.incrementAndGet());

        Run run = new AgentLoop(stuck, List.of(tool), steps(50)).run(1042, "Anything.");

        assertThat(run.stop()).isEqualTo(StopReason.REPEATED_CALL);
        // Asked three times. The tool ran once; the second time the model was told it had the result.
        assertThat(run.modelCalls()).isEqualTo(3);
        assertThat(tool.calls).hasValue(1);
    }

    @Test
    void aModelThatNeverStopsAskingIsStoppedByTheStepBudget() {
        var tool = new CountingTool();
        var modelCalls = new AtomicInteger();
        Model neverSatisfied = (instructions, conversation, tools, timeout) -> asksForSomethingNew(modelCalls.incrementAndGet());

        Run run = new AgentLoop(neverSatisfied, List.of(tool), steps(4)).run(1042, "Anything.");

        assertThat(run.stop()).isEqualTo(StopReason.STEP_BUDGET);
        assertThat(run.answer()).isEqualTo(AgentLoop.HANDED_OVER);
        assertThat(run.modelCalls()).isEqualTo(4);
        assertThat(tool.calls).hasValue(4);
    }

    @Test
    void theTokenBudgetStopsTheLoopBeforeACallThatWouldGoOverIt() {
        var modelCalls = new AtomicInteger();
        // Every reply reports 100 tokens in and 10 out. Two calls use 220; a third would bring at least 100 more.
        Model neverSatisfied = (instructions, conversation, tools, timeout) -> asksForSomethingNew(modelCalls.incrementAndGet());

        Run run = new AgentLoop(neverSatisfied, List.of(new CountingTool()), new Budget(50, 300, Duration.ofMinutes(1), true))
            .run(1042, "Anything.");

        assertThat(run.stop()).isEqualTo(StopReason.TOKEN_BUDGET);
        assertThat(run.modelCalls()).isEqualTo(2);
        assertThat(run.inputTokens() + run.outputTokens()).isEqualTo(220);
    }

    @Test
    void theTimeBudgetStopsTheLoopWhenTheModelIsSlow() {
        var modelCalls = new AtomicInteger();
        Model slow = (instructions, conversation, tools, timeout) -> {
            sleep(120);
            return asksForSomethingNew(modelCalls.incrementAndGet());
        };

        Run run = new AgentLoop(slow, List.of(new CountingTool()), new Budget(50, 1_000_000, Duration.ofMillis(300), true))
            .run(1042, "Anything.");

        assertThat(run.stop()).isEqualTo(StopReason.TIME_BUDGET);
        assertThat(run.modelCalls()).isBetween(2, 3);
    }

    @Test
    void eachModelCallIsToldHowMuchTimeIsLeft() {
        var timeouts = new java.util.ArrayList<Duration>();
        Model watching = (instructions, conversation, tools, timeout) -> {
            timeouts.add(timeout);
            sleep(60);
            return asksForSomethingNew(timeouts.size());
        };

        new AgentLoop(watching, List.of(new CountingTool()), new Budget(3, 1_000_000, Duration.ofSeconds(5), true)).run(1042,
                "Anything.");

        assertThat(timeouts).hasSize(3);
        assertThat(timeouts.get(2)).isLessThan(timeouts.get(0));
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        }
        catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    void aModelThatAnswersAtOnceUsesOneStep() {
        JsonNode message = ModelWire.JSON.readTree("""
                {"type": "message", "content": [{"type": "output_text", "text": "Your bill is paid."}]}""");
        Model answersAtOnce = (instructions, conversation, tools, timeout) -> new Reply(200, List.of(message), new Usage(50, 5),
                null);

        Run run = new AgentLoop(answersAtOnce, List.of(), steps(4)).run(1042, "Is my bill paid?");

        assertThat(run.stop()).isEqualTo(StopReason.ANSWERED);
        assertThat(run.answer()).isEqualTo("Your bill is paid.");
        assertThat(run.modelCalls()).isEqualTo(1);
    }
}
