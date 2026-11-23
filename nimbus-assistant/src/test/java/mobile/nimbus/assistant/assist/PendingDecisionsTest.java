package mobile.nimbus.assistant.assist;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import mobile.nimbus.assistant.assist.PendingDecisions.Parked;
import org.junit.jupiter.api.Test;

/** "Once" has to hold while the first caller is still at work. This test arranges exactly that moment. */
class PendingDecisionsTest {

    @Test
    void aSecondCallerThatArrivesWhileTheFirstIsStillWorkingGetsTheSameOutcome() throws Exception {
        var pending = new PendingDecisions();
        String id = pending.park(new Parked(null, null, null, 0, 0));
        var firstIsWorking = new CountDownLatch(1);
        var letTheFirstFinish = new CountDownLatch(1);
        var timesRun = new AtomicInteger();

        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<Optional<String>> first = executor.submit(() -> pending.decideOnce(id, parked -> {
                timesRun.incrementAndGet();
                firstIsWorking.countDown();
                await(letTheFirstFinish);
                return "payment recorded";
            }));
            firstIsWorking.await(5, TimeUnit.SECONDS);
            Future<Optional<String>> second = executor.submit(() -> pending.decideOnce(id, parked -> {
                timesRun.incrementAndGet();
                return "payment recorded a second time";
            }));
            Thread.sleep(200); // long enough for a second caller that does not wait to have answered already
            letTheFirstFinish.countDown();

            assertThat(second.get()).isEqualTo(first.get()).contains("payment recorded");
        }
        assertThat(timesRun).hasValue(1);
    }

    @Test
    void whenTheWorkThrowsNothingIsKeptAndTheSameIdCanBeTriedAgain() {
        var pending = new PendingDecisions();
        String id = pending.park(new Parked(null, null, null, 0, 0));

        assertThatThrownBy(() -> pending.decideOnce(id, parked -> {
            throw new IllegalStateException("the model call after the tool timed out");
        })).isInstanceOf(IllegalStateException.class);

        // This is the weak spot: the tool may already have run when the work threw.
        assertThat(pending.decideOnce(id, parked -> "second attempt")).contains("second attempt");
    }

    @Test
    void aSecondCallerIsNotLeftWaitingWhenTheFirstOneFails() throws Exception {
        var pending = new PendingDecisions();
        String id = pending.park(new Parked(null, null, null, 0, 0));
        var firstIsWorking = new CountDownLatch(1);
        var letTheFirstFail = new CountDownLatch(1);

        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<Optional<String>> first = executor.submit(() -> pending.decideOnce(id, parked -> {
                firstIsWorking.countDown();
                await(letTheFirstFail);
                throw new StackOverflowError("an Error, not an exception");
            }));
            firstIsWorking.await(5, TimeUnit.SECONDS);
            Future<Optional<String>> second = executor.submit(() -> pending.decideOnce(id, parked -> "second"));
            Thread.sleep(200);
            letTheFirstFail.countDown();

            assertThatThrownBy(first::get).hasRootCauseInstanceOf(StackOverflowError.class);
            // Either it waited on the first promise and is told of the failure, or it came after and ran.
            try {
                assertThat(second.get(5, TimeUnit.SECONDS)).contains("second");
            }
            catch (ExecutionException toldOfTheFailure) {
                assertThat(toldOfTheFailure).hasRootCauseInstanceOf(StackOverflowError.class);
            }
        }
    }

    @Test
    void anIdThatWasNeverIssuedStaysUnknownHoweverOftenItIsAsked() {
        var pending = new PendingDecisions();

        assertThat(pending.decideOnce("no-such-id", parked -> "x")).isEmpty();
        assertThat(pending.decideOnce("no-such-id", parked -> "x")).isEmpty();
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(5, TimeUnit.SECONDS);
        }
        catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }
}
