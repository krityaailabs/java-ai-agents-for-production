package mobile.nimbus.assistant.credit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import mobile.nimbus.assistant.assist.ToolRefusal;
import org.junit.jupiter.api.Test;

/** Section 17: when the desk stops asking billing, for how long, and what does not count. */
class BreakerTest {

    /** A clock that a test moves by hand. */
    static final class Hands extends Clock {

        Instant now = Instant.parse("2026-12-01T10:00:00Z");

        @Override
        public Instant instant() {
            return this.now;
        }

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

    }

    final Hands clock = new Hands();

    /** How often billing was really asked. */
    final AtomicInteger asked = new AtomicInteger();

    final AtomicBoolean billingIsDown = new AtomicBoolean(true);

    /** As the properties have it: 10 attempts looked at, at least 4, half of them failed, open for 30 seconds. One attempt for each write. */
    final PatientWriter writer = new PatientWriter(credit -> {
        this.asked.incrementAndGet();
        if (this.billingIsDown.get()) {
            throw new DeskWriter.OutcomeUnknown("The tools server could not say whether billing took the credit");
        }
    }, 1, Duration.ofMillis(10), Duration.ofMillis(10), PatientWriter.breaker(10, 4, 50, Duration.ofSeconds(30), this.clock));

    void writeAndFail(int times) {
        for (int n = 0; n < times; n++) {
            String reference = "ref-" + n;
            assertThatThrownBy(() -> this.writer.write(PatientWriterTest.approved(reference))).isInstanceOf(IllegalStateException.class);
        }
    }

    @Test
    void afterFourFailedWritesTheNextOneIsNotTriedAtAll() {
        writeAndFail(3);
        assertThat(this.writer.breaker().getState()).isEqualTo(CircuitBreaker.State.CLOSED);
        writeAndFail(1);
        assertThat(this.writer.breaker().getState()).isEqualTo(CircuitBreaker.State.OPEN);

        assertThatThrownBy(() -> this.writer.write(PatientWriterTest.approved("ref-5"))).isInstanceOf(CallNotPermittedException.class);
        // Billing was asked four times, not five.
        assertThat(this.asked).hasValue(4);
    }

    @Test
    void afterThirtySecondsOneWriteIsTriedAndItsOutcomeDecides() {
        writeAndFail(4);
        this.clock.now = this.clock.now.plusSeconds(29);
        assertThatThrownBy(() -> this.writer.write(PatientWriterTest.approved("ref-5"))).isInstanceOf(CallNotPermittedException.class);

        this.clock.now = this.clock.now.plusSeconds(2);
        this.billingIsDown.set(false);
        assertThatCode(() -> this.writer.write(PatientWriterTest.approved("ref-6"))).doesNotThrowAnyException();

        assertThat(this.writer.breaker().getState()).isEqualTo(CircuitBreaker.State.CLOSED);
        assertThat(this.asked).hasValue(5);
    }

    @Test
    void whenTheOneWriteThatIsTriedFailsTheBreakerOpensAgain() {
        writeAndFail(4);
        this.clock.now = this.clock.now.plusSeconds(31);

        writeAndFail(1);

        assertThat(this.writer.breaker().getState()).isEqualTo(CircuitBreaker.State.OPEN);
        assertThatThrownBy(() -> this.writer.write(PatientWriterTest.approved("ref-7"))).isInstanceOf(CallNotPermittedException.class);
    }

    @Test
    void aNoFromTheToolsServerIsBillingAtWorkAndOpensNothing() {
        PatientWriter refusing = new PatientWriter(credit -> {
            throw new ToolRefusal("Billing did not take this credit. Nothing was written.");
        }, 1, Duration.ofMillis(10), Duration.ofMillis(10), PatientWriter.breaker(10, 4, 50, Duration.ofSeconds(30), this.clock));
        for (int n = 0; n < 10; n++) {
            assertThatThrownBy(() -> refusing.write(PatientWriterTest.approved("ref"))).isInstanceOf(ToolRefusal.class);
        }

        assertThat(refusing.breaker().getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    @Test
    void everyAttemptOfTheRetryCountsAndAnAttemptThatTheBreakerStopsIsNotTriedAgain() {
        // Three attempts for each write. The first write fails three times, the second once: four failures, and open.
        PatientWriter patient = new PatientWriter(credit -> {
            this.asked.incrementAndGet();
            throw new DeskWriter.OutcomeUnknown("The tools server could not say whether billing took the credit");
        }, 3, Duration.ofMillis(10), Duration.ofMillis(10), PatientWriter.breaker(10, 4, 50, Duration.ofSeconds(30), this.clock));

        assertThatThrownBy(() -> patient.write(PatientWriterTest.approved("ref-1"))).isInstanceOf(IllegalStateException.class);
        assertThat(this.asked).hasValue(3);
        // Its first attempt was the fourth failure, and the breaker opened; the second was not let through. The first may
        // have written the credit, so the write as a whole is not known.
        assertThatThrownBy(() -> patient.write(PatientWriterTest.approved("ref-2"))).isInstanceOf(IllegalStateException.class)
            .hasCauseInstanceOf(CallNotPermittedException.class);

        assertThat(this.asked).hasValue(4);
        assertThat(patient.breaker().getState()).isEqualTo(CircuitBreaker.State.OPEN);
    }

    @Test
    void aWriteThatTheBreakerStoppedAfterAnAttemptWhoseOutcomeIsNotKnownIsNotKnownEither() {
        // A breaker that opens after two failures: two attempts whose outcome is not known, then one that is not let through.
        PatientWriter patient = new PatientWriter(credit -> {
            this.asked.incrementAndGet();
            throw new DeskWriter.OutcomeUnknown("The tools server could not say whether billing took the credit");
        }, 3, Duration.ofMillis(10), Duration.ofMillis(10), PatientWriter.breaker(10, 2, 50, Duration.ofSeconds(30), this.clock));

        // "Not tried" is true of the last attempt only. The first two may have written it.
        assertThatThrownBy(() -> patient.write(PatientWriterTest.approved("ref-1"))).isInstanceOf(IllegalStateException.class)
            .hasCauseInstanceOf(CallNotPermittedException.class);
        assertThat(this.asked).hasValue(2);
    }

    @Test
    void aDeskThatIsTurnedAwayIsNotCountedAgainstBilling() {
        io.github.resilience4j.circuitbreaker.CircuitBreaker breaker = io.github.resilience4j.circuitbreaker.CircuitBreaker.of("t",
                PatientWriter.breaker(10, 4, 50, java.time.Duration.ofSeconds(30), java.time.Clock.systemUTC()));
        for (int n = 0; n < 10; n++) {
            try {
                breaker.executeRunnable(() -> {
                    throw new DeskWriter.NotAllowed("turned away", null);
                });
            }
            catch (DeskWriter.NotAllowed expected) {
                // as it should
            }
        }

        assertThat(breaker.getState()).isEqualTo(io.github.resilience4j.circuitbreaker.CircuitBreaker.State.CLOSED);
        assertThat(breaker.getMetrics().getNumberOfFailedCalls()).isZero();
        // Not a success either: ignored, so a half open breaker is not closed by it.
        assertThat(breaker.getMetrics().getNumberOfSuccessfulCalls()).isZero();
    }
}
