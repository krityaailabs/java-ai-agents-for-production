package mobile.nimbus.assistant.loop;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;

import com.sun.net.httpserver.HttpServer;
import mobile.nimbus.assistant.access.AccessTokens;
import mobile.nimbus.assistant.loop.AgentLoop.Run;
import mobile.nimbus.assistant.loop.AgentLoop.StopReason;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The bug that a broken run found: a server that lists a tool with no parameters, and a pin
 * that somebody set to exactly that. Such a tool is now not offered, like any other tool that
 * the server cannot describe.
 */
class SchemalessToolTest {

    static final String LISTED = """
            {"name":"recentBills","title":"Recent bills","description":"List the most recent bills of the customer."}""";

    HttpServer server;

    @BeforeEach
    void aServerThatForgotTheParameters() throws Exception {
        this.server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        this.server.createContext("/mcp", exchange -> {
            exchange.getRequestBody().readAllBytes();
            byte[] body = ("{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"tools\":[" + LISTED + "],\"ttlMs\":0}}")
                .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        this.server.start();
    }

    @AfterEach
    void stop() {
        this.server.stop(0);
    }

    @Test
    void aToolListedWithoutParametersIsNotOfferedEvenWhenItIsPinned() {
        var wire = new McpWire("http://localhost:" + this.server.getAddress().getPort() + "/mcp", Duration.ofSeconds(2),
                new AccessTokens("selfservice-app", "a-secret", "bills:read", "http://localhost:1"));
        String pinnedAsListed = ToolPins.fingerprint(ModelWire.JSON.readTree(LISTED));
        var tool = new RemoteTool(wire, "recentBills", pinnedAsListed);
        Model answersWithoutTools = (instructions, conversation, tools, timeout) -> {
            assertThat(tools).isEmpty();
            return RouterTest.words("I will pass this on to an adviser.");
        };

        Run run = new AgentLoop(answersWithoutTools, List.of(tool), AgentLoopErrorsTest.ROOMY).run(1042, "Is my newest bill paid?");

        assertThat(tool.available()).isFalse();
        assertThat(run.stop()).isEqualTo(StopReason.ANSWERED);
    }

}
