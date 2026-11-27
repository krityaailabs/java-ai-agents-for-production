package mobile.nimbus.assistant.credit;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;

import mobile.nimbus.assistant.credit.Credits.Credit;

/**
 * The solution of lab s15, part 5: which of the proposals that wait should somebody be reminded
 * of. It looks at a list and a clock, and at nothing else, so it can be tested without a
 * database. Copy it to nimbus-assistant/src/main/java/mobile/nimbus/assistant/credit/.
 */
public final class Reminders {

    private Reminders() {
    }

    /**
     * @param waiting proposals, in any order and of any status
     * @param after how long a proposal may wait before somebody is reminded
     * @return one line for each proposal that still waits and has waited longer than that, the oldest first
     */
    public static List<String> due(List<Credit> waiting, Instant now, Duration after) {
        return waiting.stream()
            .filter(one -> one.status().equals(Credits.WAITING))
            .filter(one -> Duration.between(one.since(), now).compareTo(after) > 0)
            .sorted(Comparator.comparing(Credit::since))
            .map(one -> "%s has waited %d hours: %s rupees, bill %d, charge %s".formatted(one.reference(),
                    Duration.between(one.since(), now).toHours(), one.amount().toPlainString(), one.billId(), one.chargeCode()))
            .toList();
    }

}
