package mobile.nimbus.assistant.desk;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import mobile.nimbus.assistant.BillingClient.Bill;
import mobile.nimbus.assistant.BillingClient.Line;

/**
 * Why one bill is higher or lower than the bill before it, worked out in plain Java. No model
 * is involved: the bills are numbers, and comparing numbers is what code is for.
 *
 * @param difference newest total minus previous total
 * @param changes the charge lines that differ between the two bills, in the order of the newest bill
 */
public record BillRise(String previousPeriod, BigDecimal previousTotal, String newestPeriod, BigDecimal newestTotal,
        BigDecimal difference, List<Change> changes) {

    /**
     * One kind of charge that is not the same on both bills.
     *
     * @param before the amount on the previous bill; null if the charge is new
     * @param after the amount on the newest bill; null if the charge is gone
     */
    public record Change(String description, BigDecimal before, BigDecimal after, BigDecimal difference) {
    }

    public static BillRise between(Bill previous, Bill newest) {
        Map<String, Line> before = byCode(previous);
        Map<String, Line> after = byCode(newest);
        var changes = new ArrayList<Change>();
        for (Line line : after.values()) {
            Line old = before.get(line.code());
            if (old == null) {
                changes.add(new Change(line.description(), null, line.amount(), line.amount()));
            }
            else if (old.amount().compareTo(line.amount()) != 0) {
                changes.add(new Change(line.description(), old.amount(), line.amount(),
                        line.amount().subtract(old.amount())));
            }
        }
        for (Line old : before.values()) {
            if (!after.containsKey(old.code())) {
                changes.add(new Change(old.description(), old.amount(), null, old.amount().negate()));
            }
        }
        return new BillRise(previous.period(), previous.amountDue(), newest.period(), newest.amountDue(),
                newest.amountDue().subtract(previous.amountDue()), List.copyOf(changes));
    }

    private static Map<String, Line> byCode(Bill bill) {
        var lines = new LinkedHashMap<String, Line>();
        for (Line line : bill.lines()) {
            // Two lines with the same charge code are added up.
            lines.merge(line.code(), line,
                    (one, two) -> new Line(one.code(), one.description(), one.amount().add(two.amount())));
        }
        return lines;
    }

    /** The comparison as sentences, written by a template. Correct, and not pleasant to read aloud. */
    public String inWords() {
        var text = new StringBuilder();
        int direction = this.difference.signum();
        if (direction == 0) {
            text.append("The %s bill is the same as the %s bill: %s.".formatted(this.newestPeriod, this.previousPeriod,
                    rupees(this.newestTotal)));
        }
        else {
            text.append("The %s bill is %s %s than the %s bill: %s against %s.".formatted(this.newestPeriod,
                    rupees(this.difference.abs()), direction > 0 ? "higher" : "lower", this.previousPeriod,
                    rupees(this.newestTotal), rupees(this.previousTotal)));
        }
        for (Change change : this.changes) {
            if (change.before() == null) {
                text.append(" New: %s, %s.".formatted(change.description(), rupees(change.after())));
            }
            else if (change.after() == null) {
                text.append(" Gone: %s, %s.".formatted(change.description(), rupees(change.before())));
            }
            else {
                text.append(" %s: %s, was %s.".formatted(change.description(), rupees(change.after()),
                        rupees(change.before())));
            }
        }
        return text.toString();
    }

    static String rupees(BigDecimal amount) {
        return "₹%,.2f".formatted(amount);
    }
}
