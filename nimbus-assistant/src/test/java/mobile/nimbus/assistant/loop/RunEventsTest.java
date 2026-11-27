package mobile.nimbus.assistant.loop;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CyclicBarrier;

import mobile.nimbus.assistant.loop.AgentLoop.Run;
import mobile.nimbus.assistant.loop.AgentLoop.StopReason;
import mobile.nimbus.assistant.loop.ParallelToolsTest.AsksForBoth;
import mobile.nimbus.assistant.loop.ParallelToolsTest.MeetingTool;
import mobile.nimbus.assistant.loop.RunEvent.ModelCalled;
import mobile.nimbus.assistant.loop.RunEvent.Started;
import mobile.nimbus.assistant.loop.RunEvent.Stopped;
import mobile.nimbus.assistant.loop.RunEvent.ToolFinished;
import mobile.nimbus.assistant.loop.RunEvent.ToolStarted;
import org.junit.jupiter.api.Test;

/** What a listener is told about a run, in which order, and on which thread. */
class RunEventsTest {

    static final Budget ROOMY = new Budget(6, 1_000_000, Duration.ofSeconds(30), true);

    @Test
    void aRunTellsItsListenerEverythingInOrderFromStartToStop() {
        var events = new ArrayList<RunEvent>();
        var meeting = new CyclicBarrier(2);

        Run run = new AgentLoop(new AsksForBoth(), List.of(new MeetingTool("amountDue", meeting), new MeetingTool("recentBills", meeting)),
                ROOMY)
            .run(1042, "Anything.", events::add);

        assertThat(events).extracting(event -> event.getClass().getSimpleName())
            .containsExactly("Started", "ModelCalled", "ToolStarted", "ToolStarted", "ToolFinished", "ToolFinished",
                    "ModelCalled", "Stopped");
        assertThat(events.getFirst()).isEqualTo(new Started(events.getFirst().atMillis(), 1042));
        // Both tools were announced before either was done, and in the order in which the model asked.
        assertThat(events.subList(2, 4)).extracting(event -> ((ToolStarted) event).name()).containsExactly("amountDue", "recentBills");
        assertThat(events.subList(4, 6)).extracting(event -> ((ToolFinished) event).name()).containsExactly("amountDue", "recentBills");
        assertThat(events.getLast()).isEqualTo(new Stopped(events.getLast().atMillis(), StopReason.ANSWERED, run.answer()));
    }

    @Test
    void theTraceOfARunIsMadeFromTheSameEvents() {
        var events = new ArrayList<RunEvent>();
        var meeting = new CyclicBarrier(2);

        Run run = new AgentLoop(new AsksForBoth(), List.of(new MeetingTool("amountDue", meeting), new MeetingTool("recentBills", meeting)),
                ROOMY)
            .run(1042, "Anything.", events::add);

        // A model call and a finished tool call are steps of the trace. Nothing else is, and nothing is missing.
        List<Long> told = events.stream().filter(event -> event instanceof ModelCalled || event instanceof ToolFinished)
            .map(RunEvent::atMillis).toList();
        assertThat(run.steps()).extracting(AgentLoop.Step::atMillis).containsExactlyElementsOf(told);
    }

    @Test
    void aListenerIsCalledOnTheThreadOfTheRunAlsoWhenToolsRanOnTheirOwn() {
        var threads = new ArrayList<Thread>();
        var meeting = new CyclicBarrier(2);

        new AgentLoop(new AsksForBoth(), List.of(new MeetingTool("amountDue", meeting), new MeetingTool("recentBills", meeting)), ROOMY)
            .run(1042, "Anything.", event -> threads.add(Thread.currentThread()));

        assertThat(threads).hasSize(8).containsOnly(Thread.currentThread());
    }

    @Test
    void aRunWhoseThreadIsInterruptedStopsAndSaysWhy() {
        var model = new AsksForBoth();
        var slow = new ParallelToolsTest.FiveSeconds("recentBills");
        var alsoSlow = new ParallelToolsTest.FiveSeconds("amountDue");

        // The listener hangs up as soon as the first tool is announced.
        Run run = new AgentLoop(model, List.of(slow, alsoSlow), ROOMY).run(1042, "Anything.", event -> {
            if (event instanceof ToolStarted) {
                Thread.currentThread().interrupt();
            }
        });
        // The flag is still set, as it should be. This test's own thread needs it gone.
        assertThat(Thread.interrupted()).isTrue();

        assertThat(run.stop()).isEqualTo(StopReason.CANCELLED);
        assertThat(run.millis()).isLessThan(2000);
        // No second model call was made for an answer that nobody would read.
        assertThat(model.sent).hasSize(1);
        // And the tools were never started: the run was cancelled before its branches began.
        assertThat(run.millis()).isLessThan(500);
        assertThat(slow.interrupted).isFalse();
        assertThat(alsoSlow.interrupted).isFalse();
    }

    @Test
    void aRunThatIsInterruptedWhileItsToolsAreRunningStopsThemToo() throws InterruptedException {
        var model = new AsksForBoth();
        var slow = new ParallelToolsTest.FiveSeconds("recentBills");
        var alsoSlow = new ParallelToolsTest.FiveSeconds("amountDue");
        var runs = new java.util.concurrent.atomic.AtomicReference<Run>();

        Thread runner = Thread.ofVirtual().start(
                () -> runs.set(new AgentLoop(model, List.of(slow, alsoSlow), ROOMY).run(1042, "Anything.")));
        // Long enough for both branches to be inside their tools.
        Thread.sleep(300);
        runner.interrupt();
        runner.join(2000);

        assertThat(runs.get()).isNotNull();
        assertThat(runs.get().stop()).isEqualTo(StopReason.CANCELLED);
        assertThat(model.sent).hasSize(1);
        assertThat(slow.wasCutOff()).isTrue();
        assertThat(alsoSlow.wasCutOff()).isTrue();
    }

    @Test
    void noEventCarriesMoreOfAToolResultThanTheTraceDoes() {
        var events = new ArrayList<RunEvent>();
        String longResult = "x".repeat(500);
        var tool = new AgentLoopBudgetTest.CountingTool() {
            @Override
            public String call(tools.jackson.databind.JsonNode arguments, int customerId) {
                return longResult;
            }
        };
        Model once = (instructions, conversation, tools, timeout) -> conversation.size() == 1
                ? AgentLoopBudgetTest.asksForTheTool(1) : RouterTest.words("Done.");

        new AgentLoop(once, List.of(tool), ROOMY).run(1042, "Anything.", events::add);

        assertThat(events.toString()).doesNotContain("x".repeat(61));
    }

}
