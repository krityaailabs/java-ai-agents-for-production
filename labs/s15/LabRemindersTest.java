package mobile.nimbus.assistant.credit;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import mobile.nimbus.assistant.credit.Credits.Credit;
import org.junit.jupiter.api.Test;

/**
 * Lab s15, part 5. Copy this file to
 * nimbus-assistant/src/test/java/mobile/nimbus/assistant/credit/ and make it pass.
 *
 * A proposal that nobody decides on expires after 72 hours, and the customer is told to ask
 * again. That is a bad end for a request that was right. Before it comes to that, somebody
 * should be reminded. Write a class Reminders in mobile.nimbus.assistant.credit with one static
 * method, due, that picks from the proposals that wait the ones that have waited longer than a
 * given time, and returns one line for each, the one that has waited longest first.
 */
class LabRemindersTest {

    static final Instant NOW = Instant.parse("2026-11-27T10:00:00Z");

    static Credit waitingSince(String reference, String since, String amount) {
        return new Credit(reference, 1042, "Take it off.", 90311, "ROAM", "International roaming pack, 7 days",
                new BigDecimal("399.00"), new BigDecimal(amount), "Did not travel.", Credits.WAITING, Instant.parse(since), null,
                null, null, 0, null, null);
    }

    @Test
    void aProposalThatHasWaitedLongerThanTheLimitIsDueAndAYoungerOneIsNot() {
        List<Credit> waiting = List.of(waitingSince("old", "2026-11-26T08:00:00Z", "399.00"),
                waitingSince("young", "2026-11-27T07:00:00Z", "100.00"));

        List<String> due = Reminders.due(waiting, NOW, Duration.ofHours(24));

        assertThat(due).hasSize(1);
        assertThat(due.getFirst()).contains("old").doesNotContain("young");
    }

    @Test
    void aLineSaysHowLongInWholeHoursAndHowMuchAndForWhichBill() {
        List<String> due = Reminders.due(List.of(waitingSince("old", "2026-11-26T08:00:00Z", "399.00")), NOW, Duration.ofHours(24));

        // 26 hours, and not "1 day": an adviser reads this at a glance.
        assertThat(due.getFirst()).isEqualTo("old has waited 26 hours: 399.00 rupees, bill 90311, charge ROAM");
    }

    @Test
    void theOneThatHasWaitedLongestComesFirstWhateverTheOrderOfTheList() {
        List<Credit> waiting = List.of(waitingSince("b", "2026-11-25T10:00:00Z", "50.00"),
                waitingSince("a", "2026-11-24T10:00:00Z", "60.00"), waitingSince("c", "2026-11-26T09:00:00Z", "70.00"));

        List<String> due = Reminders.due(waiting, NOW, Duration.ofHours(24));

        assertThat(due).extracting(line -> line.substring(0, 1)).containsExactly("a", "b", "c");
    }

    @Test
    void exactlyAtTheLimitIsNotYetDue() {
        List<Credit> waiting = List.of(waitingSince("edge", "2026-11-26T10:00:00Z", "399.00"));

        assertThat(Reminders.due(waiting, NOW, Duration.ofHours(24))).isEmpty();
    }

    @Test
    void aProposalThatNoLongerWaitsIsNeverDue() {
        Credit decided = new Credit("done", 1042, "Take it off.", 90311, "ROAM", "International roaming pack, 7 days",
                new BigDecimal("399.00"), new BigDecimal("399.00"), "Did not travel.", Credits.APPROVED,
                Instant.parse("2026-11-20T10:00:00Z"), "asha.k", null, Instant.parse("2026-11-20T11:00:00Z"), 0, null, null);

        assertThat(Reminders.due(List.of(decided), NOW, Duration.ofHours(24))).isEmpty();
    }

}
