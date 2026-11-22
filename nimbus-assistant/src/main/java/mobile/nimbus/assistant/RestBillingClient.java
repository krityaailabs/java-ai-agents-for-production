package mobile.nimbus.assistant;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/** Calls the billing service and turns its column-shaped answer into something readable. */
@Component
public class RestBillingClient implements BillingClient {

    /** The billing service's own shape: amtDue in paise, stat as one letter. */
    record RawBill(int blId, int custId, String blPrd, int amtDue, String dueDt, String stat) {
    }

    private final RestClient http;

    public RestBillingClient(RestClient.Builder builder, @Value("${nimbus.billing.base-url}") String baseUrl) {
        this.http = builder.baseUrl(baseUrl).build();
    }

    @Override
    public Optional<LatestBill> latestBill(int customerId) {
        List<RawBill> bills = this.http.get()
            .uri("/customers/{custId}/bills", customerId)
            .retrieve()
            .body(new ParameterizedTypeReference<List<RawBill>>() {
            });
        if (bills == null || bills.isEmpty()) {
            return Optional.empty();
        }
        RawBill newest = bills.getFirst();
        return Optional.of(new LatestBill(newest.blId(), newest.blPrd().substring(0, 4) + "-" + newest.blPrd().substring(4),
                BigDecimal.valueOf(newest.amtDue(), 2).toPlainString(), "INR", newest.dueDt(), status(newest.stat())));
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
