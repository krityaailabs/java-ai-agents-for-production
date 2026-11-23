package mobile.nimbus.assistant.assist;

import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.BDDMockito.given;

import java.util.List;
import java.util.Optional;

import mobile.nimbus.assistant.BillingClient;
import mobile.nimbus.assistant.BillingClient.Bill;
import mobile.nimbus.assistant.BillingClient.OwnedBill;
import mobile.nimbus.assistant.summary.RecordedBills;

/** Makes a stand-in for billing answer as the real service did on the day of recording. */
public final class BillingAsRecorded {

    private BillingAsRecorded() {
    }

    public static void teach(BillingClient billing) {
        given(billing.lastBills(anyInt(), anyInt())).willAnswer(call -> {
            List<Bill> all = RecordedBills.of(call.getArgument(0, Integer.class));
            int count = Math.min(call.getArgument(1, Integer.class), all.size());
            return all.subList(all.size() - Math.max(count, 0), all.size());
        });
        given(billing.recordPayment(anyInt())).willReturn(BillingClient.PaymentOutcome.RECORDED);
        given(billing.billById(anyInt())).willAnswer(call -> {
            int billId = call.getArgument(0, Integer.class);
            for (int customerId : new int[] { 1042, 1105, 1163 }) {
                for (Bill bill : RecordedBills.of(customerId)) {
                    if (bill.billId() == billId) {
                        return Optional.of(new OwnedBill(customerId, bill));
                    }
                }
            }
            return Optional.empty();
        });
    }
}
