package mobile.nimbus.lines;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import mobile.nimbus.lines.Line.Reason;
import mobile.nimbus.lines.Line.State;
import mobile.nimbus.lines.LineAnswer.Busy;
import mobile.nimbus.lines.LineAnswer.Known;
import mobile.nimbus.lines.LineAnswer.Unavailable;

import org.junit.jupiter.api.Test;

/** The short memory, with a clock that the test moves and a system behind that the test scripts. */
class RememberedLinesTest {

    private final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-11-27T04:00:00Z"));

    /** What the systems behind will answer next, in order. The last entry is repeated. */
    private final List<LineAnswer> script = new CopyOnWriteArrayList<>();

    private final AtomicInteger asked = new AtomicInteger();

    private final Lines behind = (customerId, callerWaits) -> {
        int n = this.asked.getAndIncrement();
        LineAnswer next = this.script.get(Math.min(n, this.script.size() - 1));
        return next instanceof Known known ? new Known(known.line(), this.now.get()) : next;
    };

    private final Lines lines = new RememberedLines(this.behind, Duration.ofSeconds(60), this.now::get);

    private static Known barred() {
        return new Known(new Line("1105", State.BARRED, Reason.UNPAID_BILL, LocalDate.parse("2026-10-21")), Instant.EPOCH);
    }

    private void later(int seconds) {
        this.now.updateAndGet(time -> time.plusSeconds(seconds));
    }

    @Test
    void theSecondQuestionWithinAMinuteIsAnsweredFromMemoryAndSaysHowOldItIs() {
        this.script.add(barred());

        LineAnswer first = this.lines.of(1105);
        later(59);
        LineAnswer second = this.lines.of(1105);

        assertThat(this.asked).hasValue(1);
        assertThat(second).isEqualTo(first);
        assertThat(((Known) second).asOf()).isEqualTo(Instant.parse("2026-11-27T04:00:00Z"));
    }

    @Test
    void afterAMinuteTheNetworkIsAskedAgain() {
        this.script.add(barred());

        this.lines.of(1105);
        later(60);
        LineAnswer second = this.lines.of(1105);

        assertThat(this.asked).hasValue(2);
        assertThat(((Known) second).asOf()).isEqualTo(Instant.parse("2026-11-27T04:01:00Z"));
    }

    @Test
    void anotherCustomerIsNeverAnsweredFromThisCustomersMemory() {
        this.script.add(barred());

        this.lines.of(1105);
        this.lines.of(1042);

        assertThat(this.asked).hasValue(2);
    }

    @Test
    void aFailureIsNotRemembered() {
        this.script.addAll(List.of(new Busy(), barred()));

        assertThat(this.lines.of(1105)).isEqualTo(new Busy());
        assertThat(this.lines.of(1105)).isInstanceOf(Known.class);
        assertThat(this.asked).hasValue(2);
    }

    @Test
    void anAnswerThatIsTooOldIsNotPassedOnWhenTheNetworkFailsLater() {
        this.script.addAll(List.of(barred(), new Unavailable()));

        this.lines.of(1105);
        later(61);

        assertThat(this.lines.of(1105)).isEqualTo(new Unavailable());
    }

    @Test
    void withNoTimeToRememberEveryQuestionGoesToTheNetwork() {
        this.script.add(barred());
        Lines forgetful = new RememberedLines(this.behind, Duration.ZERO, this.now::get);

        forgetful.of(1105);
        forgetful.of(1105);

        assertThat(this.asked).hasValue(2);
    }

    @Test
    // Each asks for itself: the second does not wait for the first, as lecture 18.5 says. The system behind lets
    // nobody out until both have arrived, so a second question that waited would never get there.
    void twoQuestionsAtTheSameMomentBothGetAnAnswer() throws Exception {
        var bothInside = new CountDownLatch(2);
        var calls = new AtomicInteger();
        Lines slow = (customerId, callerWaits) -> {
            calls.incrementAndGet();
            bothInside.countDown();
            try {
                if (!bothInside.await(5, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("the second question did not come to the network: it waited");
                }
            }
            catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            return new Known(barred().line(), this.now.get());
        };
        Lines remembering = new RememberedLines(slow, Duration.ofSeconds(60), this.now::get);
        var together = new CountDownLatch(1);
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<LineAnswer>> both = List.of(threads.submit(() -> {
                together.await();
                return remembering.of(1105);
            }), threads.submit(() -> {
                together.await();
                return remembering.of(1105);
            }));
            together.countDown();

            for (Future<LineAnswer> one : both) {
                assertThat(one.get()).isInstanceOf(Known.class);
            }
        }
        assertThat(calls).hasValue(2);
        // Then the answer is in memory, and the third question does not go to the network.
        remembering.of(1105);
        assertThat(calls).hasValue(2);
    }

    @Test
    void moreCustomersThanThereIsRoomForEmptyTheMemoryAndDoNotGrowIt() {
        this.script.add(barred());
        RememberedLines small = new RememberedLines(this.behind, Duration.ofSeconds(60), this.now::get);

        for (int customer = 1; customer <= RememberedLines.ROOM + 1; customer++) {
            small.of(customer);
        }

        assertThat(small.size()).isLessThanOrEqualTo(RememberedLines.ROOM);
    }

    @Test
    void aBarredLineWithoutItsReasonIsNotRemembered() {
        this.script.add(new Known(new Line("1105", State.BARRED, Reason.NOT_KNOWN, null), Instant.EPOCH));
        this.script.add(barred());

        this.lines.of(1105);
        LineAnswer second = this.lines.of(1105);

        assertThat(this.asked).hasValue(2);
        assertThat(((Known) second).line().reason()).isEqualTo(Reason.UNPAID_BILL);
    }

}
