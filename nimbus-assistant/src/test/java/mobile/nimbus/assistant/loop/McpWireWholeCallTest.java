package mobile.nimbus.assistant.loop;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.Executors;

import com.sun.net.httpserver.HttpServer;
import mobile.nimbus.assistant.access.AccessTokens;
import org.junit.jupiter.api.Test;

/**
 * Section 17. The timeout of an HTTP request in Java ends when the response's headers arrive. A server that sends its
 * headers and then stalls in the middle of the body would hold the caller for as long as it stalls. The wire bounds the
 * whole call by the same time.
 */
class McpWireWholeCallTest {

    @Test
    void aBodyThatStallsAfterItsHeadersIsCutOffAtTheTimeout() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/mcp", exchange -> {
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, 0);
            exchange.getResponseBody().write("{\"jsonrpc\":\"2.0\",".getBytes(StandardCharsets.UTF_8));
            exchange.getResponseBody().flush();
            try {
                Thread.sleep(10_000);
            }
            catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
            }
            exchange.close();
        });
        server.setExecutor(Executors.newThreadPerTaskExecutor(Thread.ofVirtual().factory()));
        server.start();
        try {
            McpWire wire = new McpWire("http://127.0.0.1:" + server.getAddress().getPort() + "/mcp", Duration.ofSeconds(1),
                    new AccessTokens("a-test-host", "not-used", "bills:read", "http://localhost:9000"), "a-test");
            long started = System.nanoTime();

            assertThatThrownBy(wire::listTools).isInstanceOf(IllegalStateException.class).hasMessageContaining("did not answer within");

            assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(3));
        }
        finally {
            server.stop(0);
        }
    }

    @Test
    void aToolThatHasItsOwnTimeoutIsWaitedForLongerThanTheOthers() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/mcp", exchange -> {
            try {
                Thread.sleep(700);
            }
            catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
            }
            byte[] body = "{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{}}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.setExecutor(Executors.newThreadPerTaskExecutor(Thread.ofVirtual().factory()));
        server.start();
        try {
            McpWire wire = new McpWire("http://127.0.0.1:" + server.getAddress().getPort() + "/mcp", Duration.ofMillis(300),
                    new AccessTokens("a-test-host", "not-used", "bills:read", "http://localhost:9000"), "a-test",
                    Map.of("slowTool", Duration.ofSeconds(3)));
            var noArguments = ModelWire.JSON.createObjectNode();

            assertThat(wire.callTool("slowTool", noArguments, 1042)).isNotNull();
            assertThatThrownBy(() -> wire.callTool("otherTool", noArguments, 1042)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("did not answer within 300 ms");
        }
        finally {
            server.stop(0);
        }
    }

}
