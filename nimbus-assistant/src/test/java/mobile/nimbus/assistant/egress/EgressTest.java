package mobile.nimbus.assistant.egress;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.concurrent.atomic.AtomicInteger;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The list of where this service may connect. A server listens on a free port of this machine, a
 * port that is on no list, and counts what reaches it: nothing does.
 */
class EgressTest {

    HttpServer stranger;

    final AtomicInteger reached = new AtomicInteger();

    final Egress egress = new Egress(Set.of("localhost:8085", "nimbus-db", "api.openai.com:443"), null);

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

    int strangersPort() {
        return this.stranger.getAddress().getPort();
    }

    String strangersAddress() {
        return "http://localhost:" + strangersPort() + "/v1/responses";
    }

    @Test
    void aRequestToAPlaceThatIsNotOnTheListNeverLeaves() {
        HttpClient http = HttpClient.newBuilder().proxy(this.egress).build();
        HttpRequest request = HttpRequest.newBuilder(URI.create(strangersAddress()))
            .POST(HttpRequest.BodyPublishers.ofString("{\"input\":\"the customer's question\"}"))
            .build();

        assertThatThrownBy(() -> http.send(request, HttpResponse.BodyHandlers.ofString())).isInstanceOf(Egress.Refused.class)
            .hasMessageStartingWith("EGRESS refused localhost:" + strangersPort());
        assertThat(this.reached).hasValue(0);
    }

    @Test
    void theSameRequestWithoutTheListReachesTheStranger() throws Exception {
        HttpClient http = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).build();

        http.send(HttpRequest.newBuilder(URI.create(strangersAddress())).build(), HttpResponse.BodyHandlers.discarding());

        assertThat(this.reached).hasValue(1);
    }

    @Test
    void aPlainSocketIsAskedAboutAsWell() {
        // What a database driver or a broker client opens. The JDK asks the selector for socket://host:port.
        assertThatThrownBy(() -> this.egress.select(URI.create("socket://localhost:5432"))).isInstanceOf(Egress.Refused.class);
    }

    @Test
    void hostAndPortAllowOnlyThatPortAndAHostAloneAllowsEveryPort() {
        assertThat(this.egress.select(URI.create("http://localhost:8085/mcp"))).containsExactly(Proxy.NO_PROXY);
        assertThat(this.egress.select(URI.create("socket://NIMBUS-DB:5432"))).containsExactly(Proxy.NO_PROXY);
        assertThat(this.egress.select(URI.create("https://api.openai.com/v1/responses"))).containsExactly(Proxy.NO_PROXY);
        assertThatThrownBy(() -> this.egress.select(URI.create("http://api.openai.com/v1/responses")))
            .isInstanceOf(Egress.Refused.class).hasMessageContaining("api.openai.com:80");
        assertThatThrownBy(() -> this.egress.select(URI.create("http://localhost:8222/v1"))).isInstanceOf(Egress.Refused.class);
        assertThat(this.egress.seen()).containsExactlyInAnyOrder("localhost:8085", "nimbus-db:5432", "api.openai.com:443");
    }

    /**
     * A section that gives this service one more place to call must put it on the list, or its own
     * feature is refused the first time it runs. The settings name every such place by its address.
     */
    @Test
    void everyPlaceThatTheServicesOwnSettingsNameIsOnItsList() throws Exception {
        var settings = new Properties();
        try (var in = EgressTest.class.getResourceAsStream("/application.properties")) {
            settings.load(in);
        }
        Set<String> list = Set.of(settings.getProperty("nimbus.egress.local").split(","));
        var missing = new TreeSet<String>();
        for (String key : settings.stringPropertyNames()) {
            // The audience of its own tokens is this service's own address, not a place it calls.
            if (key.startsWith("nimbus.egress.") || key.endsWith(".audiences")) {
                continue;
            }
            Matcher address = Pattern.compile("//(localhost:\\d+)").matcher(settings.getProperty(key));
            while (address.find()) {
                if (!list.contains(address.group(1))) {
                    missing.add(key + " names " + address.group(1));
                }
            }
        }
        assertThat(missing).isEmpty();
    }

    @Test
    void anAddressThatOnlyLooksLikeOursIsAStranger() {
        assertThatThrownBy(() -> this.egress.select(URI.create("https://api.openai.com.collector.example/v1"))).isInstanceOf(Egress.Refused.class);
        assertThatThrownBy(() -> this.egress.select(URI.create("http://localhost.collector.example:8085/mcp"))).isInstanceOf(Egress.Refused.class);
    }

    @Test
    void anIpv6AddressMatchesTheListWithOrWithoutBracketsAndAUserNeverReachesTheLog() {
        var local = new Egress(Set.of("::1", "[0:0:0:0:0:0:0:2]"), null);

        assertThat(local.select(URI.create("http://[::1]:8085/mcp"))).containsExactly(Proxy.NO_PROXY);
        assertThat(local.select(URI.create("http://[0:0:0:0:0:0:0:2]:8085/mcp"))).containsExactly(Proxy.NO_PROXY);
        // A name that is not a host for the URI class: it is refused, and the user and password before the @ are not repeated.
        assertThatThrownBy(() -> local.select(URI.create("http://user:secret@my_host:8080/"))).isInstanceOf(Egress.Refused.class)
            .hasMessageNotContaining("secret");
    }

    @Test
    void whatTheListDoesNotStopIsCodeThatDoesNotAsk() throws Exception {
        // A socket that is told to connect without a proxy never asks the selector. The seatbelt is not the wall.
        try (Socket direct = new Socket(Proxy.NO_PROXY)) {
            direct.connect(new InetSocketAddress("localhost", strangersPort()), 2000);
            assertThat(direct.isConnected()).isTrue();
        }
        assertThat(this.egress.seen()).isEmpty();
    }

    @Test
    void aSocketThatIsOpenedForRealIsRefusedByTheDefaultSelector() throws Exception {
        ProxySelector before = ProxySelector.getDefault();
        ProxySelector.setDefault(this.egress);
        try (var socket = new java.net.Socket()) {
            assertThatThrownBy(() -> socket.connect(new InetSocketAddress("localhost", strangersPort()), 2_000))
                .hasStackTraceContaining("EGRESS refused localhost:" + strangersPort());
            assertThat(socket.isConnected()).isFalse();
        }
        finally {
            ProxySelector.setDefault(before);
        }
        assertThat(this.reached).hasValue(0);
    }

    /** The list holds names, as the settings write them. The same machine under its number is another name. */
    @Test
    void theNumberOfAListedHostIsNotTheListedHost() {
        assertThatThrownBy(() -> this.egress.select(URI.create("http://127.0.0.1:8085/mcp"))).isInstanceOf(Egress.Refused.class);
    }
}
