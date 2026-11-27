package mobile.nimbus.assistant.loop;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import mobile.nimbus.assistant.loop.AgentLoop.Run;
import mobile.nimbus.assistant.loop.AgentLoop.StopReason;
import mobile.nimbus.assistant.loop.ModelWire.Reply;
import mobile.nimbus.assistant.loop.ModelWire.Usage;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * Two tool calls in one reply. Whether they ran at the same time is not measured with a clock
 * here: each tool waits until the other one is running too, which only happens if they are.
 */
class ParallelToolsTest {

    static final Budget ROOMY = new Budget(6, 1_000_000, Duration.ofSeconds(30), true);

    /** A tool that does not come back before a second tool call is running beside it. */
    static class MeetingTool implements Tool {

        final String name;

        final CyclicBarrier meeting;

        final AtomicInteger calls = new AtomicInteger();

        final List<String> threads = new ArrayList<>();

        MeetingTool(String name, CyclicBarrier meeting) {
            this.name = name;
            this.meeting = meeting;
        }

        @Override
        public String name() {
            return this.name;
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
            this.calls.incrementAndGet();
            synchronized (this.threads) {
                this.threads.add(Thread.currentThread().isVirtual() ? "virtual" : "platform");
            }
            try {
                this.meeting.await(500, TimeUnit.MILLISECONDS);
            }
            catch (Exception alone) {
                throw new IllegalStateException("Nobody else was running", alone);
            }
            return "the amount due is 1,249.62 says " + this.name;
        }
    }

    static JsonNode asksFor(String id, String name) {
        return ModelWire.JSON.readTree("""
                {"type": "function_call", "call_id": "%s", "name": "%s", "arguments": "{}"}""".formatted(id, name));
    }

    static Reply words(String text) {
        return RouterTest.words(text);
    }

    /** A model that asks for both tools in its first reply and answers in its second. It keeps what it was sent. */
    static class AsksForBoth implements Model {

        final List<List<JsonNode>> sent = new ArrayList<>();

        @Override
        public Reply call(String instructions, List<JsonNode> conversation, List<Tool> tools, Duration timeout) {
            this.sent.add(List.copyOf(conversation));
            return this.sent.size() == 1
                    ? new Reply(200, List.of(asksFor("call_a", "amountDue"), asksFor("call_b", "recentBills")), new Usage(100, 10), null)
                    : words("Both looked up.");
        }
    }

    @Test
    void twoCallsOfOneReplyRunAtTheSameTime() {
        var meeting = new CyclicBarrier(2);
        var first = new MeetingTool("amountDue", meeting);
        var second = new MeetingTool("recentBills", meeting);

        Run run = new AgentLoop(new AsksForBoth(), List.of(first, second), ROOMY).run(1042, "Anything.");

        // Each tool came back, so each met the other. With one after the other, neither would have.
        assertThat(run.stop()).isEqualTo(StopReason.ANSWERED);
        assertThat(run.toolCalls()).isEqualTo(2);
        assertThat(first.threads).containsExactly("virtual");
        assertThat(second.threads).containsExactly("virtual");
    }

    @Test
    void oneAfterTheOtherTheSameToolsNeverMeet() {
        var meeting = new CyclicBarrier(2);
        var first = new MeetingTool("amountDue", meeting);
        var second = new MeetingTool("recentBills", meeting);

        Run run = new AgentLoop(new AsksForBoth(), List.of(first, second), ROOMY, Set.of(), false).run(1042, "Anything.");

        // Each waited for the other and gave up. The loop told the model that the data could not be fetched.
        assertThat(run.stop()).isEqualTo(StopReason.ANSWERED_WITHOUT_DATA);
        assertThat(first.threads).containsExactly("platform");
    }

    @Test
    void theModelReadsTheResultsInTheOrderInWhichItAsked() {
        var meeting = new CyclicBarrier(2);
        var model = new AsksForBoth();

        new AgentLoop(model, List.of(new MeetingTool("recentBills", meeting), new MeetingTool("amountDue", meeting)), ROOMY)
            .run(1042, "Anything.");

        // The second model call was sent: the question, the two calls, and the two results in the calls' order.
        List<JsonNode> second = model.sent.get(1);
        assertThat(second).hasSize(5);
        assertThat(second.get(3).path("call_id").asString()).isEqualTo("call_a");
        assertThat(second.get(3).path("output").asString()).endsWith("says amountDue");
        assertThat(second.get(4).path("call_id").asString()).isEqualTo("call_b");
        assertThat(second.get(4).path("output").asString()).endsWith("says recentBills");
    }

    /** A tool that takes five seconds, unless somebody interrupts it. */
    static class FiveSeconds extends MeetingTool {

        volatile boolean interrupted;
        private final CountDownLatch cutOff = new CountDownLatch(1);

        FiveSeconds(String name) {
            super(name, null);
        }

        /** The loop interrupts and moves on; the interrupt reaches this thread a moment later. */
        boolean wasCutOff() {
            try {
                return this.cutOff.await(2, TimeUnit.SECONDS);
            }
            catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }

        @Override
        public String call(JsonNode arguments, int customerId) {
            try {
                Thread.sleep(5000);
                return "late";
            }
            catch (InterruptedException cutOff) {
                this.interrupted = true;
                this.cutOff.countDown();
                throw new IllegalStateException("cut off", cutOff);
            }
        }
    }

    @Test
    void aBranchThatIsStillRunningWhenTheTimeIsUpIsCutOff() {
        var slow = new FiveSeconds("recentBills");
        var quick = new AgentLoopBudgetTest.CountingTool() {
            @Override
            public String name() {
                return "amountDue";
            }
        };
        var halfASecond = new Budget(6, 1_000_000, Duration.ofMillis(500), true);

        Run run = new AgentLoop(new AsksForBoth(), List.of(quick, slow), halfASecond).run(1042, "Anything.");

        // The run ended when its time was up, and not four and a half seconds later.
        assertThat(run.stop()).isEqualTo(StopReason.TIME_BUDGET);
        assertThat(run.millis()).isLessThan(2000);
        assertThat(slow.wasCutOff()).isTrue();
        // The branch that was in time is in the trace with its result. The late one has the sentence for the model.
        assertThat(run.steps()).filteredOn(step -> step.kind().equals("tool"))
            .extracting(AgentLoop.Step::outcome)
            .containsExactly("result 1", AgentLoop.UNAVAILABLE.substring(0, 57) + "...");
    }

    @Test
    void theSameCallTwiceInOneReplyRunsOnce() {
        var tool = new AgentLoopBudgetTest.CountingTool();
        Model twice = (instructions, conversation, tools, timeout) -> conversation.size() == 1
                ? new Reply(200, List.of(asksFor("call_a", "lookUp"), asksFor("call_b", "lookUp")), new Usage(100, 10), null)
                : words("Looked up.");

        Run run = new AgentLoop(twice, List.of(tool), ROOMY).run(1042, "Anything.");

        assertThat(tool.calls).hasValue(1);
        assertThat(run.toolCalls()).isEqualTo(1);
        assertThat(run.steps()).filteredOn(step -> step.kind().equals("tool")).hasSize(2);
    }

}
