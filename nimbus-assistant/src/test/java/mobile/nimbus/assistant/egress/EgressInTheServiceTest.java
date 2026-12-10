package mobile.nimbus.assistant.egress;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.InetSocketAddress;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.concurrent.atomic.AtomicInteger;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.web.client.RestClient;

/**
 * The list in the running service, not in a test of its own: the selector is in place when the
 * service has started, and the clients the service builds ask it. A server on a free port of this
 * machine, which is on no list, counts what reaches it.
 */
// The list of this test: only the replay server of the test. The tests of the assistant otherwise allow every port of this machine.
@SpringBootTest(properties = { "nimbus.replay.port=18222", "nimbus.replay.max-delay-ms=0", "nimbus.egress.allowed=localhost:18222" })
class EgressInTheServiceTest {

    @Autowired
    RestClient.Builder restClients;

    HttpServer stranger;

    final AtomicInteger reached = new AtomicInteger();

    @BeforeEach
    void aStrangerListens() throws Exception {
        this.stranger = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        this.stranger.createContext("/", exchange -> {
            this.reached.incrementAndGet();
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        this.stranger.start();
    }

    @AfterEach
    void stop() {
        this.stranger.stop(0);
    }

    String strangersAddress() {
        return "http://localhost:" + this.stranger.getAddress().getPort();
    }

    @Test
    void theServiceStartsWithTheListInPlace() {
        assertThat(ProxySelector.getDefault()).isInstanceOf(Egress.class);
    }

    @Test
    void theRestClientThatSpringBootBuildsAsksTheList() {
        RestClient billingElsewhere = this.restClients.baseUrl(strangersAddress()).build();

        assertThatThrownBy(() -> billingElsewhere.get().uri("/customers/1042/bills").retrieve().toBodilessEntity())
            .isInstanceOf(Egress.Refused.class);
        assertThat(this.reached).hasValue(0);
    }

    @Test
    void anHttpClientOfTheJdkThatIsBuiltNowAsksTheList() {
        HttpRequest request = HttpRequest.newBuilder(URI.create(strangersAddress() + "/v1/responses")).build();

        assertThatThrownBy(() -> HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.discarding()))
            .isInstanceOf(Egress.Refused.class);
        assertThat(this.reached).hasValue(0);
    }

}
