package mobile.nimbus.lines;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import mobile.nimbus.lines.Customers.Customer;
import mobile.nimbus.lines.Line.State;
import mobile.nimbus.lines.LineAnswer.Known;
import mobile.nimbus.lines.LineAnswer.NoSuchCustomer;
import mobile.nimbus.lines.LineAnswer.Unavailable;

import org.junit.jupiter.api.Test;

/** The translation, with the two old systems replaced by mocks: each test is one decision about their words. */
class LegacyLinesTest {

    private final Customers customers = mock(Customers.class);

    private final Provisioning provisioning = mock(Provisioning.class);

    static final Instant NOW = Instant.parse("2026-11-27T04:00:00Z");

    private final Lines lines = new LegacyLines(this.customers, this.provisioning, InstantSource.fixed(NOW), Duration.ofSeconds(7));

    private void customer(int id, String msisdn, String stat) {
        given(this.customers.byId(id)).willReturn(Optional.of(new Customer(id, "A Name", msisdn, "PP-499", stat)));
    }

    @Test
    void anActiveLineIsALineThatWorksAndOnlyFourDigitsOfTheNumberComeOut() {
        customer(1042, "+915550101042", "A");
        given(this.provisioning.lineStatus("+915550101042")).willReturn("ACTIVE");

        assertThat(this.lines.of(1042)).isEqualTo(new Known(new Line("1042", State.WORKING), NOW));
    }

    @Test
    void aBarredLineIsBarred() {
        customer(1105, "+915550101105", "S");
        given(this.provisioning.lineStatus("+915550101105")).willReturn("BARRED");

        assertThat(this.lines.of(1105)).isEqualTo(new Known(new Line("1105", State.BARRED), NOW));
    }

    @Test
    void aClosedAccountHasNoLineAndTheNetworkIsNotAsked() {
        customer(1288, "+915550101288", "C");

        assertThat(this.lines.of(1288)).isEqualTo(new Known(new Line("1288", State.CLOSED), NOW));
        verifyNoInteractions(this.provisioning);
    }

    @Test
    void whenTheTwoSystemsDisagreeTheNetworkIsBelieved() {
        customer(1105, "+915550101105", "S");
        given(this.provisioning.lineStatus("+915550101105")).willReturn("ACTIVE");

        assertThat(this.lines.of(1105)).isEqualTo(new Known(new Line("1105", State.WORKING), NOW));
    }

    @Test
    void aCustomerThatNobodyKnowsIsEmptyAndTheNetworkIsNotAsked() {
        given(this.customers.byId(4711)).willReturn(Optional.empty());

        assertThat(this.lines.of(4711)).isEqualTo(new NoSuchCustomer());
        verifyNoInteractions(this.provisioning);
    }

    @Test
    void aWordOfTheNetworkThatNobodyHasExplainedIsNotGuessedAt() {
        customer(1042, "+915550101042", "A");
        given(this.provisioning.lineStatus("+915550101042")).willReturn("SUSPENDED");

        assertThat(this.lines.of(1042)).isEqualTo(new Unavailable());
    }

    @Test
    void aStatusLetterThatNobodyHasExplainedIsNotGuessedAtEither() {
        customer(1042, "+915550101042", "X");

        assertThat(this.lines.of(1042)).isEqualTo(new Unavailable());
        verifyNoInteractions(this.provisioning);
    }

    @Test
    void aQuestionThatTakesLongerThanTheDeadlineIsUnavailableAtTheDeadline() throws Exception {
        customer(1042, "+915550101042", "A");
        CountDownLatch stopped = new CountDownLatch(1);
        given(this.provisioning.lineStatus("+915550101042")).willAnswer(call -> {
            try {
                Thread.sleep(3000);
            }
            catch (InterruptedException cutOff) {
                stopped.countDown();
                throw cutOff;
            }
            return "ACTIVE";
        });
        Lines impatient = new LegacyLines(this.customers, this.provisioning, InstantSource.fixed(NOW), Duration.ofMillis(500));

        long started = System.nanoTime();
        LineAnswer answer = impatient.of(1042);

        assertThat(answer).isEqualTo(new Unavailable());
        assertThat((System.nanoTime() - started) / 1_000_000).isBetween(500L, 1500L);
        // Nobody waits for that question any more, and it is stopped instead of left to run.
        assertThat(stopped.await(1, TimeUnit.SECONDS)).isTrue();
    }

    @Test
    void aCallerThatSaysItWaitsLessIsAnsweredWithinItsOwnWait() {
        customer(1042, "+915550101042", "A");
        given(this.provisioning.lineStatus("+915550101042")).willAnswer(call -> {
            Thread.sleep(3000);
            return "ACTIVE";
        });

        long started = System.nanoTime();
        LineAnswer answer = this.lines.of(1042, Duration.ofMillis(500));

        assertThat(answer).isEqualTo(new Unavailable());
        assertThat((System.nanoTime() - started) / 1_000_000).isBetween(500L, 1500L);
    }

    @Test
    void aCallerWithNoTimeLeftIsNotAskedFor() {
        assertThat(this.lines.of(1042, Duration.ZERO)).isEqualTo(new Unavailable());
        verifyNoInteractions(this.customers, this.provisioning);
    }

}
