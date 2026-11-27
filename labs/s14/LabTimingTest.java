package mobile.nimbus.assistant.loop;

import static org.assertj.core.api.Assertions.assertThat;

import mobile.nimbus.assistant.loop.AgentLoop.StopReason;
import mobile.nimbus.assistant.loop.RunEvent.AnswerHeldBack;
import mobile.nimbus.assistant.loop.RunEvent.ModelCalled;
import mobile.nimbus.assistant.loop.RunEvent.Started;
import mobile.nimbus.assistant.loop.RunEvent.Stopped;
import mobile.nimbus.assistant.loop.RunEvent.ToolFinished;
import mobile.nimbus.assistant.loop.RunEvent.ToolStarted;
import org.junit.jupiter.api.Test;

/**
 * Lab s14, part 4. Copy this file to
 * nimbus-assistant/src/test/java/mobile/nimbus/assistant/loop/ and make it pass.
 *
 * Before anybody makes a run faster, somebody has to say where its time goes. Write a class
 * Timing in mobile.nimbus.assistant.loop that implements RunListener and adds up, from the
 * events of one run, how long the run waited for the model and how long for its tools. Tools
 * that ran at the same time are waited for once, not once each.
 */
class LabTimingTest {

    /** The run of lecture 14.5 with billing slowed down, as the operator's stream showed it. */
    static Timing ofTheTwoPartQuestion() {
        var timing = new Timing();
        timing.on(new Started(0, 1042));
        timing.on(new ModelCalled(1403, "asked for 2 tool call(s)", 235, 46));
        timing.on(new ToolStarted(1404, "amountDue", "{}"));
        timing.on(new ToolStarted(1405, "recentBills", "{\"count\": 3}"));
        timing.on(new ToolFinished(2051, "amountDue", "{}", "{...}", true));
        timing.on(new ToolFinished(2673, "recentBills", "{\"count\": 3}", "[...]", true));
        timing.on(new ModelCalled(4132, "answered in words", 613, 56));
        timing.on(new Stopped(4134, StopReason.ANSWERED, "You owe ..."));
        return timing;
    }

    @Test
    void theTimeForTheModelIsFromTheEventBeforeEachModelCallToTheCallItself() {
        // 0 to 1403, and 2673 to 4132.
        assertThat(ofTheTwoPartQuestion().modelMillis()).isEqualTo(1403 + 1459);
    }

    @Test
    void toolsThatRanAtTheSameTimeAreWaitedForOnce() {
        // From the first announcement, at 1404, to the last result, at 2673. Not 647 plus 1268.
        assertThat(ofTheTwoPartQuestion().toolMillis()).isEqualTo(1269);
    }

    @Test
    void aSecondRoundOfToolsIsAddedToTheFirst() {
        var timing = new Timing();
        timing.on(new Started(0, 1042));
        timing.on(new ModelCalled(1000, "asked for 1 tool call(s)", 200, 20));
        timing.on(new ToolStarted(1001, "recentBills", "{\"count\":1}"));
        timing.on(new ToolFinished(1101, "recentBills", "{\"count\":1}", "[...]", true));
        timing.on(new ModelCalled(2000, "asked for 1 tool call(s)", 400, 20));
        timing.on(new ToolStarted(2002, "amountDue", "{}"));
        timing.on(new ToolFinished(2302, "amountDue", "{}", "{...}", true));
        timing.on(new ModelCalled(3000, "answered in words", 600, 30));
        timing.on(new Stopped(3001, StopReason.ANSWERED, "..."));

        assertThat(timing.toolMillis()).isEqualTo(100 + 300);
        assertThat(timing.modelMillis()).isEqualTo(1000 + 899 + 698);
    }

    @Test
    void theSlowToolMayBeTheFirstOneTheModelAskedFor() {
        // Results are told in the order the model asked in. Here the first one told is the later one.
        var timing = new Timing();
        timing.on(new Started(0, 1042));
        timing.on(new ModelCalled(1000, "asked for 2 tool call(s)", 235, 46));
        timing.on(new ToolStarted(1001, "recentBills", "{\"count\": 3}"));
        timing.on(new ToolStarted(1001, "amountDue", "{}"));
        timing.on(new ToolFinished(2201, "recentBills", "{\"count\": 3}", "[...]", true));
        timing.on(new ToolFinished(1601, "amountDue", "{}", "{...}", true));
        timing.on(new ModelCalled(3201, "answered in words", 613, 56));
        timing.on(new Stopped(3202, StopReason.ANSWERED, "..."));

        assertThat(timing.toolMillis()).isEqualTo(1200);
        assertThat(timing.modelMillis()).isEqualTo(1000 + 1000);
    }

    @Test
    void anAnswerThatWasHeldBackIsNotTimeForATool() {
        var timing = new Timing();
        timing.on(new Started(0, 1042));
        timing.on(new ModelCalled(900, "answered in words", 300, 40));
        timing.on(new AnswerHeldBack(901, java.util.List.of("an amount no tool returned")));
        timing.on(new ModelCalled(2400, "answered in words", 500, 40));
        timing.on(new Stopped(2401, StopReason.ANSWERED, "..."));

        assertThat(timing.toolMillis()).isZero();
        assertThat(timing.modelMillis()).isEqualTo(900 + 1499);
    }

    @Test
    void theSummaryIsOneLineThatAnOperatorCanSearchFor() {
        assertThat(ofTheTwoPartQuestion().summary()).isEqualTo("TIMING 4134 ms: model 2862 ms, tools 1269 ms, the rest 3 ms");
    }

}
