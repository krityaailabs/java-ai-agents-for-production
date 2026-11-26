package mobile.nimbus.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * The gateway in front of two stand-in servers. "bills" has recentBills and bill, "packs" has
 * roamingPacks. The self-service host may use recentBills and roamingPacks, the adviser all three.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class GatewayTest {

    /** A server behind the gateway: it lists the tools it was given and remembers what arrived. */
    static final class Behind {

        final HttpServer server;

        final List<String> bodies = new CopyOnWriteArrayList<>();

        Behind(long ttlMs, String... tools) throws Exception {
            String listed = String.join(",", List.of(tools).stream().map(tool -> "{\"name\":\"" + tool + "\"}").toList());
            this.server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            this.server.createContext("/mcp", exchange -> {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                this.bodies.add(body);
                boolean list = "tools/list".equals(exchange.getRequestHeaders().getFirst("Mcp-Method"));
                byte[] answer = (list
                        ? "{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"tools\":[" + listed + "],\"ttlMs\":" + ttlMs + "}}"
                        : "{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"content\":[{\"type\":\"text\",\"text\":\"from "
                                + exchange.getRequestHeaders().getFirst("Mcp-Name") + "\"}],\"isError\":false}}")
                    .getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, answer.length);
                exchange.getResponseBody().write(answer);
                exchange.close();
            });
            this.server.start();
        }

        String url() {
            return "http://localhost:" + this.server.getAddress().getPort() + "/mcp";
        }

    }

    static final Behind BILLS = behind(300_000, "recentBills", "bill", "amountDue");

    static final Behind PACKS = behind(60_000, "roamingPacks");

    static Behind behind(long ttlMs, String... tools) {
        try {
            return new Behind(ttlMs, tools);
        }
        catch (Exception failed) {
            throw new IllegalStateException(failed);
        }
    }

    @DynamicPropertySource
    static void routes(DynamicPropertyRegistry properties) {
        properties.add("nimbus.gateway.tools.recentBills", BILLS::url);
        properties.add("nimbus.gateway.tools.bill", BILLS::url);
        properties.add("nimbus.gateway.tools.amountDue", BILLS::url);
        properties.add("nimbus.gateway.tools.roamingPacks", PACKS::url);
        properties.add("nimbus.gateway.tools.lostTool", () -> "http://localhost:9/mcp");
        properties.add("nimbus.gateway.hosts.selfservice", () -> "recentBills,roamingPacks");
        properties.add("nimbus.gateway.hosts.adviser", () -> "recentBills,bill,roamingPacks,lostTool");
    }

    @AfterAll
    static void stop() {
        BILLS.server.stop(0);
        PACKS.server.stop(0);
    }

    @LocalServerPort
    int port;

    private final HttpClient http = HttpClient.newHttpClient();

    @BeforeEach
    void forget() {
        BILLS.bodies.clear();
        PACKS.bodies.clear();
    }

    @Test
    void aHostIsListedTheToolsOfEveryServerThatItMayUseAndNoOthers() throws Exception {
        String list = post("selfservice", "tools/list", null, "{\"jsonrpc\":\"2.0\",\"id\":7,\"method\":\"tools/list\"}").body();

        assertThat(list).contains("\"recentBills\"", "\"roamingPacks\"").doesNotContain("\"bill\"", "amountDue");
        // The id is the caller's, the list may be kept as long as the most impatient server allows, and nobody may share it.
        assertThat(list).contains("\"id\":7", "\"ttlMs\":60000", "\"cacheScope\":\"private\"");
    }

    @Test
    void aServerThatIsDownTakesOnlyItsOwnToolsOutOfTheListAndTheListIsNotKept() throws Exception {
        String list = post("adviser", "tools/list", null, "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}").body();

        assertThat(list).contains("\"recentBills\"", "\"bill\"", "\"roamingPacks\"", "\"ttlMs\":0");
    }

    @Test
    void aCallGoesToTheServerThatHasTheToolAndItsBodyArrivesUntouched() throws Exception {
        String body = "{\"jsonrpc\":\"2.0\",  \"id\":3,\"method\":\"tools/call\",\"params\":{\"name\":\"roamingPacks\",\"arguments\":{}}}";

        HttpResponse<String> answer = post("selfservice", "tools/call", "roamingPacks", body);

        assertThat(answer.body()).contains("from roamingPacks");
        assertThat(PACKS.bodies).containsExactly(body);
        assertThat(BILLS.bodies).isEmpty();
    }

    @Test
    void aToolTheHostMayNotUseIsAnUnknownToolAndNoServerHearsOfIt() throws Exception {
        HttpResponse<String> answer = post("selfservice", "tools/call", "bill",
                "{\"jsonrpc\":\"2.0\",\"id\":4,\"method\":\"tools/call\",\"params\":{\"name\":\"bill\",\"arguments\":{\"billId\":90311}}}");

        assertThat(answer.statusCode()).isEqualTo(400);
        assertThat(answer.body()).contains("\"id\":4", "\"code\":-32602", "Unknown tool: bill");
        assertThat(BILLS.bodies).isEmpty();
    }

    @Test
    void aHostNobodyNamedSeesNothing() throws Exception {
        String list = post("somebody", "tools/list", null, "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}").body();

        assertThat(list).contains("\"tools\":[]");
    }

    @Test
    void whenTheServerOfAToolDoesNotAnswerTheCallerGetsAnErrorWithNoAddressInIt() throws Exception {
        HttpResponse<String> answer = post("adviser", "tools/call", "lostTool",
                "{\"jsonrpc\":\"2.0\",\"id\":5,\"method\":\"tools/call\",\"params\":{\"name\":\"lostTool\",\"arguments\":{}}}");

        assertThat(answer.statusCode()).isEqualTo(502);
        assertThat(answer.body()).contains("\"id\":5", "did not answer").doesNotContain("localhost");
    }

    @Test
    void anythingButListAndCallIsRefused() throws Exception {
        HttpResponse<String> answer = post("adviser", "resources/list", null, "{\"jsonrpc\":\"2.0\",\"id\":6,\"method\":\"resources/list\"}");

        assertThat(answer.statusCode()).isEqualTo(404);
        assertThat(answer.body()).contains("\"code\":-32601");
    }

    private HttpResponse<String> post(String host, String method, String tool, String body) throws Exception {
        HttpRequest.Builder request = HttpRequest
            .newBuilder(URI.create("http://localhost:" + this.port + "/hosts/" + host + "/mcp"))
            .header("Content-Type", "application/json")
            .header("MCP-Protocol-Version", "2026-07-28")
            .header("Mcp-Method", method)
            .POST(HttpRequest.BodyPublishers.ofString(body));
        if (tool != null) {
            request.header("Mcp-Name", tool);
        }
        return this.http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

}
