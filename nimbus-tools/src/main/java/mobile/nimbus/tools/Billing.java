package mobile.nimbus.tools;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.springframework.security.oauth2.client.web.client.RequestAttributeClientRegistrationIdResolver.clientRegistrationId;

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

    /** One charge line of a bill as billing numbers it, with the customer the bill belongs to. Amount in rupees. */
    public record Charge(int customerId, int billId, int lineNo, String code, String description, BigDecimal amount) {
    }

    /** The charge lines of one bill, whoever it belongs to. Empty when there is no such bill. */
    public List<Charge> charges(int billId) {
        try {
            RawDetail detail = this.http.get().uri("/bills/{blId}", billId).retrieve().body(RawDetail.class);
            return detail.lns()
                .stream()
                .map(line -> new Charge(detail.hdr().custId(), billId, line.lnNo(), line.chrgCd(), line.dscr(),
                        BigDecimal.valueOf(line.amt(), 2)))
                .toList();
        }
        catch (HttpClientErrorException.NotFound notThere) {
            return List.of();
        }
    }

    /** A credit as billing has it. Only what this server needs of it. */
    record RawWritten(int lnNo, int amt, String ref) {
    }

    /**
     * The credit that billing has under this reference on this bill, if it has one: the line and the amount in rupees.
     * Empty when the bill does not exist.
     */
    public Optional<Charge> written(int billId, String reference) {
        try {
            List<RawWritten> credits = this.http.get()
                .uri("/bills/{blId}/credits", billId)
                .retrieve()
                .body(new ParameterizedTypeReference<List<RawWritten>>() {
                });
            RawWritten found = credits == null ? null
                    : credits.stream().filter(credit -> reference.equals(credit.ref())).findFirst().orElse(null);
            if (found == null) {
                return Optional.empty();
            }
            return charges(billId).stream()
                .filter(charge -> charge.lineNo() == found.lnNo())
                .findFirst()
                .map(charge -> new Charge(charge.customerId(), billId, charge.lineNo(), charge.code(), charge.description(),
                        BigDecimal.valueOf(found.amt(), 2)));
        }
        catch (HttpClientErrorException.NotFound notThere) {
            return Optional.empty();
        }
    }

    /** A credit as billing has it on one line: the amount in rupees, and the caller's reference for it. */
    public record Credited(BigDecimal amount, String reference) {
    }

    /** The credits that billing has on one charge line of one bill. Empty when there are none, or no such bill. */
    public List<Credited> creditsOn(int billId, int lineNo) {
        try {
            List<RawWritten> credits = this.http.get()
                .uri("/bills/{blId}/credits", billId)
                .retrieve()
                .body(new ParameterizedTypeReference<List<RawWritten>>() {
                });
            return credits == null ? List.of()
                    : credits.stream()
                        .filter(credit -> credit.lnNo() == lineNo)
                        .map(credit -> new Credited(BigDecimal.valueOf(credit.amt(), 2), credit.ref()))
                        .toList();
        }
        catch (HttpClientErrorException.NotFound notThere) {
            return List.of();
        }
    }

    /**
     * Section 17. The answers that are billing's no: no such bill or credit (404), the reference stands for another credit
     * (409), the request cannot be taken (422). Any other 4xx may come from something on the way, a gateway that timed
     * out (408) or that limits callers (429), or be about this server's token (401, 403): billing said nothing, and the
     * credit may still be written later. Those are no answer, as a 5xx is.
     */
    static boolean saysNo(org.springframework.http.HttpStatusCode status) {
        int code = status.value();
        return code == 404 || code == 409 || code == 422;
    }

    /** Billing looked at a credit and did not take it: the line is gone, or the reference stands for another credit. */
    public static class NotTaken extends RuntimeException {

        NotTaken(int status) {
            super("Billing answered " + status);
        }

    }

    /** What billing is sent for a credit: its own column names, the amount in paise. */
    record RawCredit(int lnNo, int amt, String rsn, String crtBy, String ref) {
    }

    /**
     * Writes a credit against one charge line into billing. This changes data. Billing takes it back only with a credit of the opposite amount: see {@link #reverse}.
     * Billing writes a reference once: asking again under the same reference changes nothing, and is answered like the first time.
     *
     * @param by who asked, for billing's own record
     * @param reference the caller's own name for this credit
     */
    public void credit(int billId, int lineNo, BigDecimal amount, String reason, String by, String reference) {
        this.http.post()
            .uri("/bills/{blId}/credits", billId)
            // Since section 22 billing writes only for a caller with a token for it. This one carries ours.
            .attributes(clientRegistrationId(BillingAccess.REGISTRATION))
            .body(new RawCredit(lineNo, amount.movePointRight(2).intValueExact(), reason, by, reference))
            .retrieve()
            // Billing's own no: it read the request and will not take it. Everything else is no answer at all.
            .onStatus(Billing::saysNo, (request, response) -> {
                throw new NotTaken(response.getStatusCode().value());
            })
            .toBodilessEntity();
    }

    /** Section 17: what billing is sent to take a credit back. */
    record RawReversal(String rsn, String crtBy, String ref) {
    }

    /**
     * Takes back the credit that billing has under {@code creditReference}, with a row of the opposite amount under
     * {@code reversalReference}. Asking again under the same reversal reference changes nothing.
     *
     * @return the amount taken back, in rupees, and the line
     * @throws NotTaken when billing read the request and said no: no such credit, or taken back already under another name
     */
    public Credited reverse(int billId, String creditReference, String reason, String by, String reversalReference) {
        RawWritten written = this.http.post()
            .uri("/bills/{blId}/credits/{ref}/reversal", billId, creditReference)
            // Taking a credit back is a write to billing too, and billing asks for the same token.
            .attributes(clientRegistrationId(BillingAccess.REGISTRATION))
            .body(new RawReversal(reason, by, reversalReference))
            .retrieve()
            .onStatus(Billing::saysNo, (request, response) -> {
                throw new NotTaken(response.getStatusCode().value());
            })
            .body(RawWritten.class);
        return new Credited(BigDecimal.valueOf(-written.amt(), 2), written.ref());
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
