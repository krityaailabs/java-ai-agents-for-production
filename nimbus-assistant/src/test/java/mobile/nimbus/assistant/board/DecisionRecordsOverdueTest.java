package mobile.nimbus.assistant.board;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/**
 * A record whose date to look again has passed is a decision nobody is answering for. This test
 * fails on the day after that date. It runs only with {@code -Dnimbus.board=strict}: in the
 * pipeline of the main branch, where somebody must act, and not in every build, where it would
 * break every old checkout on a day that has nothing to do with its code.
 *
 * "Today" is the date where the owners work ({@code nimbus.board.zone}, India by default), not the
 * date of the build machine's clock, which may be a day behind.
 */
@EnabledIfSystemProperty(named = "nimbus.board", matches = "strict")
class DecisionRecordsOverdueTest {

    /** The records somebody still answers for. A withdrawn or replaced record has nothing left to look at. */
    static final Set<String> LIVE = Set.of("accepted", "proposed");

    @Test
    void noLiveRecordIsPastItsDateToLookAgain() {
        ZoneId zone = ZoneId.of(System.getProperty("nimbus.board.zone", "Asia/Kolkata"));
        LocalDate today = LocalDate.parse(System.getProperty("nimbus.board.today", LocalDate.now(zone).toString()));
        List<String> overdue = DecisionRecordsTest.RECORDS.all()
            .stream()
            .filter(record -> LIVE.contains(record.status()))
            .filter(record -> record.lookAgainBy().isBefore(today))
            .map(record -> record.file() + ": look again by " + record.lookAgainBy() + ", owner: " + record.fields().get("Owner"))
            .toList();
        assertThat(overdue).as("records past their date to look again, on " + today).isEmpty();
    }

}
