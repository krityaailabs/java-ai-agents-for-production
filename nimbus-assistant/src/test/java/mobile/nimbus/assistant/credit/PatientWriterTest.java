package mobile.nimbus.assistant.credit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import mobile.nimbus.assistant.assist.ToolRefusal;
import mobile.nimbus.assistant.credit.Credits.Credit;
import org.junit.jupiter.api.Test;

/** Section 17: what the desk asks again, how often, and after which waits. */
class PatientWriterTest {

    /** The reference of every attempt that reached the writer, in order. */
    final List<String> attempts = new CopyOnWriteArrayList<>();

    static Credit approved(String reference) {
        return new Credit(reference, 1042, "Take it off.", 90311, "ROAM", "a charge", new BigDecimal("399.00"),
                new BigDecimal("399.00"), "The model's reason.", Credits.APPROVED, Instant.now(), "asha.k", null, Instant.now(), 0,
                null, null, null, null, null);
    }

    /** A writer that fails the first few attempts as the test says, and then writes. */
    PatientWriter failing(RuntimeException... first) {
        return new PatientWriter(credit -> {
            this.attempts.add(credit.reference());
            if (this.attempts.size() <= first.length) {
                throw first[this.attempts.size() - 1];
            }
        }, 3, Duration.ofMillis(100), Duration.ofSeconds(1));
    }

    @Test
    void anAnswerThatWasLostIsAskedForAgainUnderTheSameReference() {
        PatientWriter writer = failing(new DeskWriter.OutcomeUnknown("The tools server could not say whether billing took the credit"));

        assertThatCode(() -> writer.write(approved("ref-1"))).doesNotThrowAnyException();

        assertThat(this.attempts).containsExactly("ref-1", "ref-1");
    }

    @Test
    void aWriteThatWasNotStartedIsAskedForAgain() {
        PatientWriter writer = failing(new DeskWriter.NotStarted());

        writer.write(approved("ref-1"));

        assertThat(this.attempts).hasSize(2);
    }

    @Test
    void aNoIsAnAnswerAndIsNeverAskedForAgain() {
        PatientWriter writer = failing(new ToolRefusal("Billing did not take this credit. Nothing was written."));

        assertThatThrownBy(() -> writer.write(approved("ref-1"))).isInstanceOf(ToolRefusal.class);

        assertThat(this.attempts).hasSize(1);
    }

    @Test
    void afterTheLastAttemptTheLastFailureIsWhatTheCallerGets() {
        PatientWriter writer = failing(new DeskWriter.OutcomeUnknown("one"), new DeskWriter.OutcomeUnknown("two"),
                new DeskWriter.OutcomeUnknown("three"));

        assertThatThrownBy(() -> writer.write(approved("ref-1"))).isInstanceOf(IllegalStateException.class).hasMessage("three");

        assertThat(this.attempts).hasSize(3);
    }

    @Test
    void eachWaitIsAboutTwiceTheOneBeforeMovedAtRandomByUpToHalf() {
        List<Duration> waits = new CopyOnWriteArrayList<>();
        for (int n = 0; n < 50; n++) {
            this.attempts.clear();
            PatientWriter writer = failing(new DeskWriter.OutcomeUnknown("one"), new DeskWriter.OutcomeUnknown("two"));
            writer.retry().getEventPublisher().onRetry(event -> waits.add(event.getWaitInterval()));
            writer.write(approved("ref-" + n));
        }

        // 100 ms and then 200 ms, each anywhere from half of it to one and a half times it.
        List<Long> first = java.util.stream.IntStream.range(0, waits.size()).filter(n -> n % 2 == 0)
            .mapToObj(n -> waits.get(n).toMillis()).toList();
        assertThat(waits).hasSize(100);
        for (int n = 0; n < waits.size(); n += 2) {
            assertThat(waits.get(n).toMillis()).isBetween(50L, 150L);
            assertThat(waits.get(n + 1).toMillis()).isBetween(100L, 300L);
        }
        // Moved at random: fifty first waits are not all the same.
        assertThat(first.stream().distinct().count()).isGreaterThan(1);
    }

    @Test
    void aWriteThatWasNotStartedAfterAnAttemptWhoseOutcomeIsNotKnownIsNotKnownEither() {
        // The first attempt may have written the credit; the last one wrote nothing. Together: not known.
        PatientWriter writer = failing(new DeskWriter.OutcomeUnknown("one"), new DeskWriter.NotStarted(), new DeskWriter.NotStarted());

        assertThatThrownBy(() -> writer.write(approved("ref-1"))).isInstanceOf(IllegalStateException.class)
            .hasCauseInstanceOf(DeskWriter.NotStarted.class);
    }

    @Test
    void anIllegalStateOfOurOwnIsABugAndIsNotAskedForAgain() {
        PatientWriter writer = failing(new java.lang.IllegalStateException("A bug of ours, before anything was sent"));

        assertThatThrownBy(() -> writer.write(approved("ref-1"))).isInstanceOf(IllegalStateException.class);

        assertThat(this.attempts).hasSize(1);
    }

    @Test
    void aDeskThatIsTurnedAwayIsNotAskedForAgain() {
        PatientWriter writer = failing(new DeskWriter.NotAllowed("The tools server turned the desk away: HTTP 403", null));

        assertThatThrownBy(() -> writer.write(approved("ref-1"))).isInstanceOf(DeskWriter.NotAllowed.class);

        assertThat(this.attempts).hasSize(1);
    }
}
