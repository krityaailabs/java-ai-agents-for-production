package mobile.nimbus.tools;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

/** Calls the billing service over REST and turns its column-shaped answer into something readable. */
@Component
public class Billing {

    /** One charge on a bill, in rupees. */
    public record Line(String code, String description, BigDecimal amount) {
    }

    /** A whole bill with its charges. Period is YYYY-MM, amounts are in rupees. */
    public record Bill(int billId, String period, BigDecimal amountDue, String dueDate, String status, List<Line> lines) {
    }

    /** A bill together with the customer it belongs to. */
    public record OwnedBill(int customerId, Bill bill) {
    }

    /** The billing service's own shape: amtDue in paise, stat as one letter. */
    record RawBill(int blId, int custId, String blPrd, int amtDue, String dueDt, String stat) {
    }

    record RawLine(int lnNo, String chrgCd, String dscr, int amt) {
    }

    record RawDetail(RawBill hdr, List<RawLine> lns) {
    }

    private final RestClient http;

    public Billing(RestClient.Builder builder, @Value("${nimbus.billing.base-url}") String baseUrl) {
        this.http = builder.baseUrl(baseUrl).build();
    }

    /** The customer's newest bills with their lines, oldest first. Empty when the customer has none. */
    public List<Bill> lastBills(int customerId, int count) {
        List<RawBill> newestFirst = this.http.get()
            .uri("/customers/{custId}/bills", customerId)
            .retrieve()
            .body(new ParameterizedTypeReference<List<RawBill>>() {
            });
        if (newestFirst == null) {
            return List.of();
        }
        return newestFirst.stream()
            .limit(count)
            .map(header -> toBill(this.http.get().uri("/bills/{blId}", header.blId()).retrieve().body(RawDetail.class)))
            .toList()
            .reversed();
    }

    /** One bill with its lines, whoever it belongs to. Empty when there is no such bill. */
    public Optional<OwnedBill> billById(int billId) {
        try {
            RawDetail detail = this.http.get().uri("/bills/{blId}", billId).retrieve().body(RawDetail.class);
            return Optional.of(new OwnedBill(detail.hdr().custId(), toBill(detail)));
        }
        catch (HttpClientErrorException.NotFound notThere) {
            return Optional.empty();
        }
    }

    private static Bill toBill(RawDetail detail) {
        RawBill header = detail.hdr();
        List<Line> lines = detail.lns()
            .stream()
            .map(line -> new Line(line.chrgCd(), line.dscr(), BigDecimal.valueOf(line.amt(), 2)))
            .toList();
        return new Bill(header.blId(), header.blPrd().substring(0, 4) + "-" + header.blPrd().substring(4),
                BigDecimal.valueOf(header.amtDue(), 2), header.dueDt(), status(header.stat()), lines);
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
