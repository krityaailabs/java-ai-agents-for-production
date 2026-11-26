package mobile.nimbus.assistant.loop;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import com.sun.net.httpserver.HttpServer;
import mobile.nimbus.assistant.assist.ToolRefusal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * The remote tool against a stand-in for the tools server. The stand-in answers with JSON that
 * was copied from the real server by hand, so this test proves what our side does with such
 * answers. It cannot notice the real server changing: when the server's tool lost its customer
 * argument in section 12, the copy below was changed by hand.
 */
class RemoteToolTest {

    static final String LIST = """
            {"jsonrpc":"2.0","id":1,"result":{"tools":[{"name":"recentBills","description":"List the most recent bills of the customer, with every charge line. Bills come back oldest first. Amounts are in Indian rupees.","inputSchema":{"$schema":"https://json-schema.org/draft/2020-12/schema","additionalProperties":false,"type":"object","properties":{"count":{"type":"integer","description":"How many bills, counting back from the newest. Billing keeps three. Use 1 for the latest bill only."}},"required":["count"]}}],"ttlMs":%d,"cacheScope":"private","resultType":"complete"}}""";

    static final String BILLS = """
            {"jsonrpc":"2.0","id":1,"result":{"content":[{"type":"text","text":"[{\\"billId\\":90311,\\"status\\":\\"UNPAID\\"}]"}],"isError":false,"resultType":"complete"}}""";

    static final String REFUSED = """
            {"jsonrpc":"2.0","id":1,"result":{"content":[{"type":"text","text":"count must be between 1 and 3, but was 9"}],"isError":true,"resultType":"complete"}}""";

    static final String COULD_NOT = """
            {"jsonrpc":"2.0","id":1,"result":{"content":[{"type":"text","text":"This information cannot be fetched at the moment. Do not guess it.\\r\\n"}],"isError":true,"resultType":"complete"}}""";

    static final String UNKNOWN = """
            {"jsonrpc":"2.0","id":1,"error":{"code":-32602,"message":"Unknown tool: recentBills"}}""";

    private HttpServer server;

    private final List<String> received = new ArrayList<>();

    private final List<String> methods = new ArrayList<>();

    private String listAnswer = LIST.formatted(300_000);

    private String callAnswer = BILLS;

    private int callStatus = 200;

    private RemoteTool tool;

    @BeforeEach
    void startStandIn() throws Exception {
        this.server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        this.server.createContext("/mcp", exchange -> {
            String method = exchange.getRequestHeaders().getFirst("Mcp-Method");
            this.methods.add(method);
            this.received.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            boolean list = "tools/list".equals(method);
            byte[] answer = (list ? this.listAnswer : this.callAnswer).getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(list ? 200 : this.callStatus, answer.length);
            exchange.getResponseBody().write(answer);
            exchange.close();
        });
        this.server.start();
        McpWire wire = new McpWire("http://localhost:" + this.server.getAddress().getPort() + "/mcp", Duration.ofSeconds(2));
        this.tool = new RemoteTool(wire, "recentBills");
    }

    @AfterEach
    void stopStandIn() {
        this.server.stop(0);
    }

    @Test
    void theDescriptionIsTheServersAndTheModelIsNotOfferedTheCustomer() {
        assertThat(this.tool.description()).startsWith("List the most recent bills of the customer");

        JsonNode schema = ModelWire.JSON.readTree(this.tool.parameters());
        assertThat(schema.path("properties").has("count")).isTrue();
        assertThat(schema.path("properties").has("customerId")).isFalse();
        assertThat(schema.path("required")).hasSize(1);
        assertThat(schema.has("$schema")).isFalse();
    }

    @Test
    void theCustomerTravelsBesideTheArgumentsAndIsTheHosts() {
        String result = this.tool.call(ModelWire.JSON.readTree("{\"count\":1}"), 1042);

        assertThat(result).contains("\"billId\":90311");
        JsonNode sent = ModelWire.JSON.readTree(this.received.getLast()).path("params");
        assertThat(sent.path("_meta").path("mobile.nimbus/customerId").asInt()).isEqualTo(1042);
        assertThat(sent.path("arguments").has("customerId")).isFalse();
        assertThat(sent.path("_meta").path("io.modelcontextprotocol/protocolVersion").asString()).isEqualTo("2026-07-28");
    }

    @Test
    void aToolErrorBecomesARefusalThatTheModelWillRead() {
        this.callAnswer = REFUSED;

        assertThatThrownBy(() -> this.tool.call(ModelWire.JSON.readTree("{\"count\":9}"), 1042))
            .isInstanceOf(ToolRefusal.class)
            .hasMessage("count must be between 1 and 3, but was 9");
    }

    @Test
    void whenTheServerCouldNotFetchItIsAFailureAndNotARefusal() {
        this.callAnswer = COULD_NOT;

        assertThatThrownBy(() -> this.tool.call(ModelWire.JSON.readTree("{\"count\":1}"), 1042))
            .isInstanceOf(IllegalStateException.class)
            .isNotInstanceOf(ToolRefusal.class);
    }

    @Test
    void aProtocolErrorIsOurProblemAndNotAMessageForTheModel() {
        this.callAnswer = UNKNOWN;
        this.callStatus = 400;

        assertThatThrownBy(() -> this.tool.call(ModelWire.JSON.readTree("{\"count\":1}"), 1042))
            .isInstanceOf(McpWire.McpFailure.class)
            .isNotInstanceOf(ToolRefusal.class);
    }

    @Test
    void theListIsAskedForOnceWhileTheServerAllowsItToBeKept() {
        this.tool.description();
        this.tool.parameters();
        this.tool.description();

        assertThat(this.methods).containsExactly("tools/list");
    }

    @Test
    void withNoTimeToKeepItTheListIsAskedForEveryTime() {
        this.listAnswer = LIST.formatted(0);

        this.tool.description();
        this.tool.description();

        assertThat(this.methods).containsExactly("tools/list", "tools/list");
    }

    @Test
    void aServerThatWasNeverThereMakesTheToolUnavailableAndBreaksNothing() {
        this.server.stop(0);

        assertThat(this.tool.available()).isFalse();
    }

    @Test
    void whenTheListCannotBeRefreshedTheOldOneIsKept() {
        this.listAnswer = LIST.formatted(0);
        String before = this.tool.description();
        this.server.stop(0);

        assertThat(this.tool.available()).isTrue();
        assertThat(this.tool.description()).isEqualTo(before);
    }

    @Test
    void theLoopLeavesAnUnavailableToolOutOfTheModelCall() {
        this.server.stop(0);
        List<List<Tool>> offered = new ArrayList<>();
        Model model = (instructions, conversation, tools, timeout) -> {
            offered.add(tools);
            return AgentLoopErrorsTest.ANSWER;
        };

        AgentLoop.Run run = new AgentLoop(model, List.of(this.tool), AgentLoopErrorsTest.ROOMY).run(1042, "Is my newest bill paid?");

        // The question is answered, by a model that was offered nothing. Before this change it was an HTTP 500.
        assertThat(offered).containsExactly(List.of());
        assertThat(run.answer()).isEqualTo("Done.");
    }

}
