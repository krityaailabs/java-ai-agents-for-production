package mobile.nimbus.assistant.loop;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import mobile.nimbus.assistant.loop.AgentLoop.Run;
import mobile.nimbus.assistant.loop.AgentLoop.StopReason;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * Two failures that are nobody's but ours: a bug in a move, and a listener that throws. Neither
 * may leave a run without an end, a customer without a sentence, or an operator without a line.
 */
class EveryFailureEndsTest {

    static final Budget ROOMY = new Budget(6, 1_000_000, Duration.ofSeconds(30), true);

    /** A tool with a bug: it cannot even say what its parameters are. */
    static class BrokenTool extends AgentLoopBudgetTest.CountingTool {

        @Override
        public String parameters() {
            throw new ClassCastException("class MissingNode cannot be cast to class ObjectNode");
        }
    }

    /** A model that reads the tools it is offered, as the real one does, and then asks for the tool. */
    static final Model READS_ITS_TOOLS = (instructions, conversation, tools, timeout) -> {
        tools.forEach(Tool::parameters);
        return conversation.size() == 1 ? AgentLoopBudgetTest.asksForTheTool(1) : RouterTest.words("Done.");
    };

    @Test
    void aBugInAMoveEndsTheRunWithAReasonAndTheCustomerGetsTheUsualSentence() {
        var events = new ArrayList<RunEvent>();

        Run run = new AgentLoop(READS_ITS_TOOLS, List.of(new BrokenTool()), ROOMY).run(1042, "Anything.", events::add);

        assertThat(run.stop()).isEqualTo(StopReason.BROKEN);
        assertThat(run.answer()).isEqualTo(AgentLoop.HANDED_OVER).doesNotContain("MissingNode");
        // Whoever was watching is told that the run is over, like after any other run.
        assertThat(events.getLast()).isInstanceOf(RunEvent.Stopped.class);
    }

    @Test
    void aListenerThatThrowsIsNotToldAnythingMoreAndTheRunGoesOn() {
        var told = new ArrayList<RunEvent>();
        RunListener throwsAtTheFirstTool = event -> {
            told.add(event);
            if (event instanceof RunEvent.ToolStarted) {
                throw new IllegalStateException("the dashboard is down");
            }
        };

        Run run = new AgentLoop(READS_ITS_TOOLS, List.of(new AgentLoopBudgetTest.CountingTool()), ROOMY)
            .run(1042, "Anything.", throwsAtTheFirstTool);

        assertThat(run.stop()).isEqualTo(StopReason.ANSWERED);
        assertThat(run.answer()).isEqualTo("Done.");
        // The trace is whole: it does not depend on anybody listening.
        assertThat(run.steps()).extracting(AgentLoop.Step::kind).containsExactly("model", "tool", "model");
        assertThat(told).extracting(event -> event.getClass().getSimpleName()).containsExactly("Started", "ModelCalled", "ToolStarted");
    }

    @Test
    void aToolResultIsNotLostWhenTheListenerFailsWhileItIsTold(){
        var tool = new AgentLoopBudgetTest.CountingTool();
        List<List<JsonNode>> sent = new ArrayList<>();
        Model keeps = (instructions, conversation, tools, timeout) -> {
            sent.add(List.copyOf(conversation));
            return conversation.size() == 1 ? AgentLoopBudgetTest.asksForTheTool(1) : RouterTest.words("Done.");
        };

        new AgentLoop(keeps, List.of(tool), ROOMY).run(1042, "Anything.", event -> {
            if (event instanceof RunEvent.ToolFinished) {
                throw new IllegalStateException("the dashboard is down");
            }
        });

        // The model was called a second time, and the result of the tool was in what it was sent.
        assertThat(sent).hasSize(2);
        assertThat(sent.get(1).getLast().path("output").asString()).isEqualTo("result 1");
    }

}
