package mobile.nimbus.assistant.meter;

import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.BDDMockito.given;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import mobile.nimbus.assistant.BillingClient;
import mobile.nimbus.assistant.BillingClient.Bill;
import mobile.nimbus.assistant.BillingClient.Line;
import mobile.nimbus.assistant.BillingClient.OwnedBill;
import mobile.nimbus.assistant.summary.RecordedBills;

/**
 * Billing as it answered for the five customers of the advisers' calls (docs/traffic), on the day
 * section 23 was recorded. Three of them are section 4's; 1077 and 1210 are added here.
 */
final class TrafficBills {

    static final int[] CUSTOMERS = { 1042, 1077, 1105, 1163, 1210 };

    private TrafficBills() {
    }

    static List<Bill> of(int customerId) {
        return switch (customerId) {
            case 1077 -> List.of(paid(90102, "2026-08", "2026-09-05", "PP-799", "799.00", "143.82", "942.82"),
                    paid(90215, "2026-09", "2026-10-05", "PP-799", "799.00", "143.82", "942.82"),
                    paid(90312, "2026-10", "2026-11-05", "PP-799", "799.00", "143.82", "942.82"));
            case 1210 -> List.of(paid(90105, "2026-08", "2026-09-05", "PP-499", "499.00", "89.82", "588.82"),
                    paid(90218, "2026-09", "2026-10-05", "PP-499", "499.00", "89.82", "588.82"),
                    paid(90315, "2026-10", "2026-11-05", "PP-499", "499.00", "89.82", "588.82"));
            default -> RecordedBills.of(customerId);
        };
    }

    private static Bill paid(int id, String period, String due, String plan, String planAmount, String tax, String total) {
        return new Bill(id, period, new BigDecimal(total), due, "PAID",
                List.of(new Line("RC", "Monthly plan " + plan, new BigDecimal(planAmount)),
                        new Line("TAX", "Tax at 18%", new BigDecimal(tax))));
    }

    static void teach(BillingClient billing) {
        given(billing.lastBills(anyInt(), anyInt())).willAnswer(call -> {
            List<Bill> all = of(call.getArgument(0, Integer.class));
            int count = Math.min(call.getArgument(1, Integer.class), all.size());
            return all.subList(all.size() - Math.max(count, 0), all.size());
        });
        given(billing.billById(anyInt())).willAnswer(call -> {
            int billId = call.getArgument(0, Integer.class);
            for (int customerId : CUSTOMERS) {
                for (Bill bill : of(customerId)) {
                    if (bill.billId() == billId) {
                        return Optional.of(new OwnedBill(customerId, bill));
                    }
                }
            }
            return Optional.empty();
        });
    }
}
