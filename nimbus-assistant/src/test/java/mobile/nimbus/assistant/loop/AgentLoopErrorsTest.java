package mobile.nimbus.assistant.loop;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import mobile.nimbus.assistant.assist.ToolRefusal;
import mobile.nimbus.assistant.loop.AgentLoop.Run;
import mobile.nimbus.assistant.loop.AgentLoop.StopReason;
import mobile.nimbus.assistant.loop.ModelWire.Reply;
import mobile.nimbus.assistant.loop.ModelWire.Usage;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** What the model is told when a tool call goes wrong, and what happens when the model call itself fails. */
class AgentLoopErrorsTest {

    static final Budget ROOMY = new Budget(6, 1_000_000, Duration.ofMinutes(1), true);

    static final Reply ANSWER = new Reply(200, List.of(ModelWire.JSON.readTree("""
            {"type": "message", "content": [{"type": "output_text", "text": "Done."}]}""")), new Usage(50, 5), null);

    static Reply asksFor(String tool, String arguments) {
        var call = ModelWire.JSON.createObjectNode()
            .put("type", "function_call")
            .put("call_id", "call_1")
            .put("name", tool)
            .put("arguments", arguments);
        return new Reply(200, List.of(call), new Usage(100, 10), null);
    }

    /** A tool that does whatever the test tells it to. */
    record FixedTool(String name, java.util.function.Supplier<String> behaviour) implements Tool {

        @Override
        public String description() {
            return "A tool for tests.";
        }

        @Override
        public String parameters() {
            return "{\"type\": \"object\", \"properties\": {}, \"required\": [], \"additionalProperties\": false}";
        }

        @Override
        public String call(JsonNode arguments, int customerId) {
            return this.behaviour.get();
        }
    }

    /** Asks for one tool call, then answers; keeps what the tool result said to the model. */
    private static String whatTheModelIsTold(Reply firstReply, Tool tool) {
        var told = new ArrayList<String>();
        Model model = (instructions, conversation, tools, timeout) -> {
            if (conversation.size() == 1) {
                return firstReply;
            }
            told.add(conversation.getLast().path("output").asString());
            return ANSWER;
        };
        Run run = new AgentLoop(model, List.of(tool), ROOMY).run(1042, "Anything.");
        assertThat(run.stop()).isIn(StopReason.ANSWERED, StopReason.ANSWERED_WITHOUT_DATA);
        return told.getFirst();
    }

    @Test
    void aToolThatDoesNotExistIsNamedBackWithTheOnesThatDo() {
        var tool = new FixedTool("recentBills", () -> "bills");

        assertThat(whatTheModelIsTold(asksFor("deleteBills", "{}"), tool))
            .isEqualTo("There is no tool called deleteBills. The tools are: recentBills.");
    }

    @Test
    void argumentsThatAreNotJsonAreSentBackToTheModelAndTheToolDoesNotRun() {
        var tool = new FixedTool("recentBills", () -> {
            throw new AssertionError("the tool must not run");
        });

        assertThat(whatTheModelIsTold(asksFor("recentBills", "{count: "), tool))
            .isEqualTo("The arguments were not valid JSON. Send them again as one JSON object.");
    }

    @Test
    void aRefusalOfTheToolReachesTheModelWordForWord() {
        var tool = new FixedTool("recentBills", () -> {
            throw new ToolRefusal("count must be between 1 and 3, but was 12");
        });

        assertThat(whatTheModelIsTold(asksFor("recentBills", "{}"), tool))
            .isEqualTo("count must be between 1 and 3, but was 12");
    }

    @Test
    void anyOtherFailureOfAToolBecomesOneFixedSentence() {
        var tool = new FixedTool("recentBills", () -> {
            throw new IllegalStateException("I/O error on GET http://billing.internal:8082/customers/1042/bills");
        });

        assertThat(whatTheModelIsTold(asksFor("recentBills", "{}"), tool)).isEqualTo(AgentLoop.UNAVAILABLE)
            .doesNotContain("billing.internal");
    }

    @Test
    void aModelCallThatFailsOnTheProvidersSideIsTriedOnceMore() {
        var attempts = new ArrayList<Integer>();
        Model failsOnce = (instructions, conversation, tools, timeout) -> {
            attempts.add(attempts.size() + 1);
            return attempts.size() == 1 ? new Reply(503, List.of(), new Usage(0, 0), "overloaded") : ANSWER;
        };

        Run run = new AgentLoop(failsOnce, List.of(), ROOMY).run(1042, "Anything.");

        assertThat(run.stop()).isEqualTo(StopReason.ANSWERED);
        assertThat(attempts).hasSize(2);
    }

    @Test
    void aModelCallThatFailsTwiceEndsTheRunAndTheCustomerIsHandedOver() {
        Model down = (instructions, conversation, tools, timeout) -> new Reply(503, List.of(), new Usage(0, 0),
                "overloaded");

        Run run = new AgentLoop(down, List.of(), ROOMY).run(1042, "Anything.");

        assertThat(run.stop()).isEqualTo(StopReason.MODEL_FAILED);
        assertThat(run.answer()).isEqualTo(AgentLoop.HANDED_OVER);
    }

    @Test
    void aModelCallThatOurOwnTimeLimitCutsOffEndsTheRunAsTimeBudgetAndIsNotTriedAgain() {
        var attempts = new ArrayList<Integer>();
        Model cutOff = (instructions, conversation, tools, timeout) -> {
            attempts.add(1);
            try {
                Thread.sleep(timeout.toMillis() + 20);
            }
            catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            return new Reply(0, List.of(), new Usage(0, 0), "HttpTimeoutException: request timed out");
        };

        Run run = new AgentLoop(cutOff, List.of(), new Budget(6, 1_000_000, Duration.ofMillis(150), true)).run(1042,
                "Anything.");

        assertThat(run.stop()).isEqualTo(StopReason.TIME_BUDGET);
        assertThat(run.answer()).isEqualTo(AgentLoop.HANDED_OVER);
        assertThat(attempts).hasSize(1);
    }

    @Test
    void anAnswerGivenAfterAToolBrokeIsNotCountedAsAnAnswer() {
        var tool = new FixedTool("recentBills", () -> {
            throw new IllegalStateException("billing is down");
        });
        Model model = (instructions, conversation, tools, timeout) -> conversation.size() == 1
                ? asksFor("recentBills", "{}") : ANSWER;

        Run run = new AgentLoop(model, List.of(tool), ROOMY).run(1042, "Anything.");

        // The model said something polite. What it said was not built on data, and the run says so.
        assertThat(run.stop()).isEqualTo(StopReason.ANSWERED_WITHOUT_DATA);
    }

    @Test
    void aReplyWithNoToolCallAndNoWordsIsAFailureAndNotAnEmptyAnswer() {
        Model silent = (instructions, conversation, tools, timeout) -> new Reply(200, List.of(), new Usage(40, 0), null);

        Run run = new AgentLoop(silent, List.of(), ROOMY).run(1042, "Anything.");

        assertThat(run.stop()).isEqualTo(StopReason.MODEL_FAILED);
        assertThat(run.answer()).isEqualTo(AgentLoop.HANDED_OVER);
    }

    @Test
    void aRequestTheProviderRejectsIsNotSentAgain() {
        var attempts = new ArrayList<Integer>();
        Model rejects = (instructions, conversation, tools, timeout) -> {
            attempts.add(1);
            return new Reply(400, List.of(), new Usage(0, 0), "invalid request");
        };

        Run run = new AgentLoop(rejects, List.of(), ROOMY).run(1042, "Anything.");

        assertThat(run.stop()).isEqualTo(StopReason.MODEL_FAILED);
        assertThat(attempts).hasSize(1);
    }
}
