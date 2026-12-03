package mobile.nimbus.lines;

import java.util.Optional;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

/**
 * Asks the customer service about a customer, over REST. Its answer has the names of the
 * columns of the table behind it, and so has the record below: this class changes nothing.
 */
class Customers {

    /** The customer service's own shape. stat is one letter, and the service does not say what the letters mean. */
    record Customer(int custId, String custNm, String msisdn, String planCd, String stat) {
    }

    private final RestClient http;

    Customers(RestClient.Builder builder, @Value("${nimbus.customer.base-url}") String baseUrl) {
        this.http = builder.baseUrl(baseUrl).build();
    }

    /**
     * Empty when the customer service has no such customer. Its own way to say that is a 404 with
     * nothing in it. A 404 with a page in it comes from something else, a proxy or an address that
     * moved, and taken for "no such customer" it would tell a customer for sure that we do not know them.
     */
    Optional<Customer> byId(int customerId) {
        Customer customer;
        try {
            customer = this.http.get().uri("/customers/{custId}", customerId).retrieve().body(Customer.class);
        }
        catch (HttpClientErrorException.NotFound notThere) {
            if (notThere.getResponseBodyAsByteArray().length > 0) {
                throw notThere;
            }
            return Optional.empty();
        }
        if (customer == null || customer.custId() != customerId) {
            throw new IllegalStateException("The customer service answered about "
                    + (customer == null ? "nobody" : "customer " + customer.custId()) + " when asked about customer " + customerId);
        }
        return Optional.of(customer);
    }

}
