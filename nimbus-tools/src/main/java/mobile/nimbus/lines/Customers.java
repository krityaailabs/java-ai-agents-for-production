package mobile.nimbus.lines;

import java.util.Optional;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

/**
 * Asks the customer service about a customer, over REST. Its answer has the names of the
 * columns of the table behind it, and so has the record below: this class changes nothing.
 */
public class Customers {

    /** The customer service's own shape. stat is one letter, and the service does not say what the letters mean. */
    public record Customer(int custId, String custNm, String msisdn, String planCd, String stat) {
    }

    private final RestClient http;

    public Customers(RestClient.Builder builder, @Value("${nimbus.customer.base-url}") String baseUrl) {
        this.http = builder.baseUrl(baseUrl).build();
    }

    /** Empty when the customer service has no such customer. */
    public Optional<Customer> byId(int customerId) {
        try {
            return Optional.ofNullable(this.http.get().uri("/customers/{custId}", customerId).retrieve().body(Customer.class));
        }
        catch (HttpClientErrorException.NotFound notThere) {
            return Optional.empty();
        }
    }

}
