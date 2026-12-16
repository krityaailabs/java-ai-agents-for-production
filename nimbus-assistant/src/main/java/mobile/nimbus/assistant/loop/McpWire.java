package mobile.nimbus.assistant.loop;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.stream.Collectors;

import mobile.nimbus.assistant.access.AccessTokens;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.env.Environment;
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

    /** Section 17: the server refused the caller (HTTP 401 or 403, after one new token). An answer, not a lost one. */
    public static class Refused extends McpFailure {

        public Refused(String message) {
            super(message);
        }

    }

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();

    private final URI url;

    private final Duration timeout;

    /** A tool that may take longer than the others: its name, and how long this host waits for it. */
    private final Map<String, Duration> timeouts;

    private final AccessTokens tokens;

    private final String clientName;

    @Autowired
    public McpWire(@Value("${nimbus.tools.url:http://localhost:8085/mcp}") String url,
            @Value("${nimbus.tools.timeout:3s}") Duration timeout,
            @Qualifier("selfServiceTokens") AccessTokens tokens, Environment environment) {
        this(url, timeout, tokens, "nimbus-selfservice",
                Binder.get(environment).bind("nimbus.tools.timeouts", Bindable.mapOf(String.class, Duration.class)).orElse(Map.of()));
    }

    public McpWire(String url, Duration timeout, AccessTokens tokens) {
        this(url, timeout, tokens, "nimbus-selfservice", Map.of());
    }

    /**
     * @param clientName what this client calls itself to the server. It is a courtesy, not a proof: the token is the proof.
     */
    public McpWire(String url, Duration timeout, AccessTokens tokens, String clientName) {
        this(url, timeout, tokens, clientName, Map.of());
    }

    /**
     * @param timeouts for the tools that need more time than {@code timeout}: one request for such a tool may take as long as it says
     */
    public McpWire(String url, Duration timeout, AccessTokens tokens, String clientName, Map<String, Duration> timeouts) {
        this.clientName = clientName;
        this.url = URI.create(url);
        this.timeout = timeout;
        this.timeouts = Map.copyOf(timeouts);
        this.tokens = tokens;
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
        return callTool(name, arguments, customerId, Map.of());
    }

    /**
     * @param alsoBeside more that this host says beside the arguments, by the names the server reads:
     *        for a call that changes data, who approved it
     */
    public JsonNode callTool(String name, JsonNode arguments, int customerId, Map<String, ?> alsoBeside) {
        ObjectNode params = ModelWire.JSON.createObjectNode().put("name", name);
        params.set("arguments", arguments);
        return request("tools/call", name, params, customerId, alsoBeside);
    }

    private JsonNode request(String method, String name, ObjectNode params, Integer customerId) {
        return request(method, name, params, customerId, Map.of());
    }

    private JsonNode request(String method, String name, ObjectNode params, Integer customerId, Map<String, ?> alsoBeside) {
        // No handshake: every request says which revision it speaks and what this client can do.
        ObjectNode meta = params.putObject("_meta");
        if (customerId != null) {
            meta.put(CUSTOMER, customerId);
        }
        alsoBeside.forEach((key, value) -> {
            // A number goes as a number, as the server reads it (section 17). Everything else is text.
            if (value instanceof Number number) {
                meta.put(key, number.longValue());
            }
            else {
                meta.put(key, String.valueOf(value));
            }
        });
        meta.put("io.modelcontextprotocol/protocolVersion", VERSION);
        meta.putObject("io.modelcontextprotocol/clientCapabilities");
        meta.putObject("io.modelcontextprotocol/clientInfo").put("name", this.clientName).put("version", "0.1.0");
        ObjectNode body = ModelWire.JSON.createObjectNode().put("jsonrpc", "2.0").put("id", 1).put("method", method);
        body.set("params", params);

        String shown = this.tokens.heldFor(this.url);
        HttpResponse<String> response = post(method, name, body, shown);
        if (response.statusCode() == 401 || response.statusCode() == 403) {
            // The server wants a token, or a newer one. Get it, and ask once more: not in a loop.
            String challenge = response.headers().firstValue("WWW-Authenticate").orElse(null);
            if (this.tokens.after(this.url, response.statusCode(), challenge, shown)) {
                response = post(method, name, body, this.tokens.heldFor(this.url));
            }
            if (response.statusCode() == 401 || response.statusCode() == 403) {
                throw new Refused(method + " was refused with HTTP " + response.statusCode() + ": "
                        + response.headers().firstValue("WWW-Authenticate").orElse("no reason given"));
            }
        }
        JsonNode answer = ModelWire.JSON.readTree(json(response));
        if (answer.has("error")) {
            throw new McpFailure(method + " failed with HTTP " + response.statusCode() + ": " + answer.get("error"));
        }
        return answer.path("result");
    }

    private HttpResponse<String> post(String method, String name, ObjectNode body, String token) {
        Duration timeout = name == null ? this.timeout : this.timeouts.getOrDefault(name, this.timeout);
        HttpRequest.Builder post = HttpRequest.newBuilder(this.url)
            .timeout(timeout)
            .header("Content-Type", "application/json")
            .header("Accept", "application/json, text/event-stream")
            .header("MCP-Protocol-Version", VERSION)
            .header("Mcp-Method", method)
            .POST(HttpRequest.BodyPublishers.ofString(body.toString()));
        if (name != null) {
            post.header("Mcp-Name", name);
        }
        if (token != null) {
            post.header("Authorization", "Bearer " + token);
        }
        // The request's own timeout ends when the response's headers arrive: a body that stalls after them would hold
        // this thread for as long as it stalls. So the whole call, body and all, is bounded by the same time (section 17).
        java.util.concurrent.CompletableFuture<HttpResponse<String>> call = this.http.sendAsync(post.build(),
                HttpResponse.BodyHandlers.ofString());
        try {
            return call.get(timeout.toMillis(), java.util.concurrent.TimeUnit.MILLISECONDS);
        }
        catch (java.util.concurrent.TimeoutException late) {
            call.cancel(true);
            throw tooLate(timeout, late);
        }
        catch (InterruptedException interrupted) {
            call.cancel(true);
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for the tools server", interrupted);
        }
        catch (java.util.concurrent.ExecutionException failed) {
            if (failed.getCause() instanceof RuntimeException thrown) {
                throw thrown;
            }
            // The request's own timeout and ours end at the same moment. Whichever is first, the message is the same.
            if (failed.getCause() instanceof java.net.http.HttpTimeoutException late) {
                throw tooLate(timeout, late);
            }
            throw new IllegalStateException("The tools server at " + this.url + " did not answer: " + failed.getCause(), failed.getCause());
        }
    }

    private IllegalStateException tooLate(Duration timeout, Exception late) {
        return new IllegalStateException("The tools server at " + this.url + " did not answer within " + timeout.toMillis() + " ms", late);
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
