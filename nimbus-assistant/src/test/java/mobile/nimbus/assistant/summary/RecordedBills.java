package mobile.nimbus.assistant.summary;

import java.math.BigDecimal;
import java.util.List;

import mobile.nimbus.assistant.BillingClient.Bill;
import mobile.nimbus.assistant.BillingClient.Line;

/** What billing returned for three customers on the day the model's answers were recorded. */
public final class RecordedBills {

    private RecordedBills() {
    }

    public static List<Bill> of(int customerId) {
        return switch (customerId) {
            case 1042 -> List.of(
                    bill(90101, "2026-08", "588.82", "2026-09-05", "PAID", plan("PP-499", "499.00"), tax("89.82")),
                    bill(90214, "2026-09", "588.82", "2026-10-05", "PAID", plan("PP-499", "499.00"), tax("89.82")),
                    bill(90311, "2026-10", "1249.62", "2026-11-05", "UNPAID", plan("PP-499", "499.00"),
                            line("ROAM", "International roaming pack, 7 days", "399.00"),
                            line("DATA", "Data add-on 20 GB", "161.00"), tax("190.62")));
            case 1105 -> List.of(
                    bill(90103, "2026-08", "352.82", "2026-09-05", "PAID", plan("PP-299", "299.00"), tax("53.82")),
                    bill(90216, "2026-09", "352.82", "2026-10-05", "UNPAID", plan("PP-299", "299.00"), tax("53.82")),
                    bill(90313, "2026-10", "470.82", "2026-11-05", "UNPAID", plan("PP-299", "299.00"),
                            line("LATE", "Late payment fee", "100.00"), tax("71.82")));
            case 1163 -> List.of(
                    bill(90104, "2026-08", "1414.82", "2026-09-05", "PAID", plan("PP-1199", "1199.00"),
                            tax("215.82")),
                    bill(90217, "2026-09", "2004.82", "2026-10-05", "DISPUTED", plan("PP-1199", "1199.00"),
                            line("PREM", "Premium rate calls, 14 calls", "500.00"), tax("305.82")),
                    bill(90314, "2026-10", "1414.82", "2026-11-05", "UNPAID", plan("PP-1199", "1199.00"),
                            tax("215.82")));
            default -> List.of();
        };
    }

    private static Bill bill(int id, String period, String amount, String due, String status, Line... lines) {
        return new Bill(id, period, new BigDecimal(amount), due, status, List.of(lines));
    }

    private static Line plan(String code, String amount) {
        return line("RC", "Monthly plan " + code, amount);
    }

    private static Line tax(String amount) {
        return line("TAX", "Tax at 18%", amount);
    }

    private static Line line(String code, String description, String amount) {
        return new Line(code, description, new BigDecimal(amount));
    }
}
