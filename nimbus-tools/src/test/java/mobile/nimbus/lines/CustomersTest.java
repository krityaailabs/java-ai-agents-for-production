package mobile.nimbus.lines;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

/** The REST client against a customer service that answers as the real one does. */
class CustomersTest {

    private HttpServer service;

    private Customers customers;

    @BeforeEach
    void start() throws Exception {
        this.service = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        this.service.createContext("/customers/", exchange -> {
            boolean known = exchange.getRequestURI().getPath().equals("/customers/1105");
            byte[] body = (known ? "{\"custId\":1105,\"custNm\":\"Farah Qureshi\",\"msisdn\":\"+915550101105\",\"planCd\":\"PP-299\",\"stat\":\"S\"}"
                    : "").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(known ? 200 : 404, known ? body.length : -1);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        this.service.start();
        this.customers = new Customers(RestClient.builder(), "http://localhost:" + this.service.getAddress().getPort());
    }

    @AfterEach
    void stop() {
        this.service.stop(0);
    }

    @Test
    void aCustomerComesBackInTheServicesOwnShape() {
        assertThat(this.customers.byId(1105)).hasValueSatisfying(customer -> {
            assertThat(customer.msisdn()).isEqualTo("+915550101105");
            assertThat(customer.stat()).isEqualTo("S");
        });
    }

    @Test
    void aCustomerThatTheServiceDoesNotKnowIsEmptyAndNotAnError() {
        assertThat(this.customers.byId(4711)).isEmpty();
    }

}
