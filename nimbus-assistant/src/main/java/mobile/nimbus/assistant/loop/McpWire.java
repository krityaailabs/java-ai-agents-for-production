package mobile.nimbus.assistant.loop;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * This host's MCP client, written by hand: one server, the 2026-07-28 revision of the
 * protocol, over HTTP. That revision has no handshake and no session, so a request is one
 * POST and this class keeps nothing between two of them.
 */
@Component
public class McpWire {

    static final String VERSION = "2026-07-28";

    /** The server answered with a JSON-RPC error: the request itself was wrong, or the server is. */
    public static class McpFailure extends RuntimeException {

        public McpFailure(String message) {
            super(message);
        }

    }

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();

    private final URI url;

    private final Duration timeout;

    public McpWire(@Value("${nimbus.tools.url:http://localhost:8085/mcp}") String url,
            @Value("${nimbus.tools.timeout:3s}") Duration timeout) {
        this.url = URI.create(url);
        this.timeout = timeout;
    }

    /** The entry of a request's _meta that says whose data is meant. The tools server reads it. */
    static final String CUSTOMER = "mobile.nimbus/customerId";

    /** What the server offers: the result of tools/list. */
    public JsonNode listTools() {
        return request("tools/list", null, ModelWire.JSON.createObjectNode(), null);
    }

    /**
     * Runs one tool on the server: the result of tools/call.
     *
     * @param customerId who is asking. It travels beside the arguments, where no model writes.
     */
    public JsonNode callTool(String name, JsonNode arguments, int customerId) {
        ObjectNode params = ModelWire.JSON.createObjectNode().put("name", name);
        params.set("arguments", arguments);
        return request("tools/call", name, params, customerId);
    }

    private JsonNode request(String method, String name, ObjectNode params, Integer customerId) {
        // No handshake: every request says which revision it speaks and what this client can do.
        ObjectNode meta = params.putObject("_meta");
        if (customerId != null) {
            meta.put(CUSTOMER, customerId);
        }
        meta.put("io.modelcontextprotocol/protocolVersion", VERSION);
        meta.putObject("io.modelcontextprotocol/clientCapabilities");
        meta.putObject("io.modelcontextprotocol/clientInfo").put("name", "nimbus-selfservice").put("version", "0.1.0");
        ObjectNode body = ModelWire.JSON.createObjectNode().put("jsonrpc", "2.0").put("id", 1).put("method", method);
        body.set("params", params);

        HttpRequest.Builder post = HttpRequest.newBuilder(this.url)
            .timeout(this.timeout)
            .header("Content-Type", "application/json")
            .header("Accept", "application/json, text/event-stream")
            .header("MCP-Protocol-Version", VERSION)
            .header("Mcp-Method", method)
            .POST(HttpRequest.BodyPublishers.ofString(body.toString()));
        if (name != null) {
            post.header("Mcp-Name", name);
        }
        HttpResponse<String> response;
        try {
            response = this.http.send(post.build(), HttpResponse.BodyHandlers.ofString());
        }
        catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for the tools server", interrupted);
        }
        catch (java.io.IOException unreachable) {
            throw new IllegalStateException("The tools server at " + this.url + " did not answer: " + unreachable, unreachable);
        }
        JsonNode answer = ModelWire.JSON.readTree(json(response));
        if (answer.has("error")) {
            throw new McpFailure(method + " failed with HTTP " + response.statusCode() + ": " + answer.get("error"));
        }
        return answer.path("result");
    }

    /** A server may answer with plain JSON, or with an event stream that carries the JSON as an event. This assumes one event. */
    private static String json(HttpResponse<String> response) {
        if (!response.headers().firstValue("Content-Type").orElse("").startsWith("text/event-stream")) {
            return response.body();
        }
        return response.body()
            .lines()
            .filter(line -> line.startsWith("data:"))
            .map(line -> line.substring(5).trim())
            .collect(Collectors.joining());
    }

}
