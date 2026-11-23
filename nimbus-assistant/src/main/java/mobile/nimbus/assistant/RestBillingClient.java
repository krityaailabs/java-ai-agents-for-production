package mobile.nimbus.assistant;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

/** Calls the billing service and turns its column-shaped answer into something readable. */
@Component
public class RestBillingClient implements BillingClient {

    /** The billing service's own shape: amtDue in paise, stat as one letter. */
    record RawBill(int blId, int custId, String blPrd, int amtDue, String dueDt, String stat) {
    }

    record RawLine(int lnNo, String chrgCd, String dscr, int amt) {
    }

    record RawDetail(RawBill hdr, List<RawLine> lns) {
    }

    private final RestClient http;

    public RestBillingClient(RestClient.Builder builder, @Value("${nimbus.billing.base-url}") String baseUrl) {
        this.http = builder.baseUrl(baseUrl).build();
    }

    @Override
    public Optional<LatestBill> latestBill(int customerId) {
        List<RawBill> bills = billsOf(customerId);
        if (bills.isEmpty()) {
            return Optional.empty();
        }
        RawBill newest = bills.getFirst();
        return Optional.of(new LatestBill(newest.blId(), period(newest.blPrd()), rupees(newest.amtDue()).toPlainString(),
                "INR", newest.dueDt(), status(newest.stat())));
    }

    /** Billing has no call for "bills with their lines", so this is one call for the list and one per bill. */
    @Override
    public List<Bill> lastBills(int customerId, int count) {
        return billsOf(customerId).stream()
            .limit(count)
            .map(header -> toBill(this.http.get().uri("/bills/{blId}", header.blId()).retrieve().body(RawDetail.class)))
            .toList()
            .reversed();
    }

    @Override
    public Optional<OwnedBill> billById(int billId) {
        try {
            RawDetail detail = this.http.get().uri("/bills/{blId}", billId).retrieve().body(RawDetail.class);
            return Optional.of(new OwnedBill(detail.hdr().custId(), toBill(detail)));
        }
        catch (HttpClientErrorException.NotFound ex) {
            return Optional.empty();
        }
    }

    @Override
    public PaymentOutcome recordPayment(int billId) {
        try {
            this.http.post().uri("/bills/{blId}/payments", billId).retrieve().toBodilessEntity();
            return PaymentOutcome.RECORDED;
        }
        catch (HttpClientErrorException.Conflict ex) {
            // Billing answers 409 both for a bill that is already paid and for one that does not exist.
            return billById(billId).isPresent() ? PaymentOutcome.ALREADY_PAID : PaymentOutcome.NO_SUCH_BILL;
        }
    }

    private static Bill toBill(RawDetail detail) {
        RawBill header = detail.hdr();
        List<Line> lines = detail.lns()
            .stream()
            .map(line -> new Line(line.chrgCd(), line.dscr(), rupees(line.amt())))
            .toList();
        return new Bill(header.blId(), period(header.blPrd()), rupees(header.amtDue()), header.dueDt(),
                status(header.stat()), lines);
    }

    /** Newest first, as billing returns them. */
    private List<RawBill> billsOf(int customerId) {
        List<RawBill> bills = this.http.get()
            .uri("/customers/{custId}/bills", customerId)
            .retrieve()
            .body(new ParameterizedTypeReference<List<RawBill>>() {
            });
        return bills == null ? List.of() : bills;
    }

    private static String period(String blPrd) {
        return blPrd.substring(0, 4) + "-" + blPrd.substring(4);
    }

    private static BigDecimal rupees(int paise) {
        return BigDecimal.valueOf(paise, 2);
    }

    private static String status(String stat) {
        return switch (stat) {
            case "U" -> "UNPAID";
            case "P" -> "PAID";
            case "D" -> "DISPUTED";
            default -> "UNKNOWN(" + stat + ")";
        };
    }
}
