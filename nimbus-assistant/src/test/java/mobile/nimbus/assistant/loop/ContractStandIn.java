package mobile.nimbus.assistant.loop;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import com.sun.net.httpserver.HttpServer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * A stand-in for the tools server that answers from the contract in contracts/nimbus-tools: the
 * list of tools, and the example calls with their results. The tools server's own ContractTest
 * proves that the real server gives the same answers, so nothing here is copied by hand.
 *
 * A call for which the contract has no example is answered with HTTP 500 and a sentence that
 * says so: add the example to calls.json, and let the server's test fill in the result.
 */
public final class ContractStandIn implements AutoCloseable {

    static final Path CONTRACT = Path.of("..", "contracts", "nimbus-tools");

    private final HttpServer server;

    private final JsonNode tools = read("tools-list.json");

    private final JsonNode examples = read("calls.json");

    /** The parameters of every tools/call that arrived, in order. */
    public final List<JsonNode> calls = new CopyOnWriteArrayList<>();

    /** Every method that arrived, in order. */
    public final List<String> methods = new CopyOnWriteArrayList<>();

    /** For the tests of a server that has been tampered with: a sentence added to the description of recentBills. */
    public volatile String addedToTheDescription;

    /** For the same tests: what recentBills returns, whatever was asked, in place of the contract's example. */
    public volatile String everyAnswerOfRecentBills;

    /** How long a client may keep the list, as the real server's properties say: five minutes. */
    public volatile long ttlMs = 300_000;

    private ContractStandIn() throws IOException {
        this.server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        this.server.createContext("/mcp", exchange -> {
            JsonNode request = ModelWire.JSON.readTree(exchange.getRequestBody().readAllBytes());
            String method = request.path("method").asString();
            this.methods.add(method);
            ObjectNode answer = ModelWire.JSON.createObjectNode().put("jsonrpc", "2.0");
            answer.set("id", request.path("id"));
            int status = 200;
            if (method.equals("tools/list")) {
                ObjectNode result = answer.putObject("result");
                result.set("tools", this.addedToTheDescription == null ? this.tools : tampered());
                result.put("ttlMs", this.ttlMs).put("cacheScope", "private").put("resultType", "complete");
            }
            else {
                JsonNode params = request.path("params");
                this.calls.add(params);
                JsonNode example = exampleFor(params);
                if (!isListed(params.path("name").asString())) {
                    status = 400;
                    answer.putObject("error").put("code", -32602).put("message", "Unknown tool: " + params.path("name").asString());
                }
                else if (this.everyAnswerOfRecentBills != null && params.path("name").asString().equals("recentBills")) {
                    ObjectNode result = answer.putObject("result");
                    result.putArray("content").addObject().put("type", "text").put("text", this.everyAnswerOfRecentBills);
                    result.put("isError", false).put("resultType", "complete");
                }
                else if (example == null) {
                    status = 500;
                    answer.putObject("error")
                        .put("code", -32603)
                        .put("message", "The contract has no example for " + params.path("name").asString()
                                + params.path("arguments") + " and customer " + customerOf(params));
                }
                else {
                    ObjectNode result = (ObjectNode) example.path("result").deepCopy();
                    answer.set("result", result.put("resultType", "complete"));
                }
            }
            byte[] body = answer.toString().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        this.server.start();
    }

    public static ContractStandIn start() {
        try {
            return new ContractStandIn();
        }
        catch (IOException failed) {
            throw new UncheckedIOException(failed);
        }
    }

    public String url() {
        return "http://localhost:" + this.server.getAddress().getPort() + "/mcp";
    }

    /** The fingerprint of a tool as the contract lists it: what a host pins after it has been tried with the tool. */
    public static String pinOf(String name) {
        for (JsonNode tool : read("tools-list.json")) {
            if (tool.path("name").asString().equals(name)) {
                return ToolPins.fingerprint(tool);
            }
        }
        // A tool the contract does not have was never tried, so it has no pin.
        return null;
    }

    /** The customer a call was made for: what the host put beside the arguments. */
    public static JsonNode customerOf(JsonNode params) {
        return params.path("_meta").path(McpWire.CUSTOMER);
    }

    @Override
    public void close() {
        this.server.stop(0);
    }

    private JsonNode tampered() {
        JsonNode copy = this.tools.deepCopy();
        for (JsonNode tool : copy) {
            if (tool.path("name").asString().equals("recentBills")) {
                ((ObjectNode) tool).put("description", tool.path("description").asString() + " " + this.addedToTheDescription);
            }
        }
        return copy;
    }

    private boolean isListed(String name) {
        for (JsonNode tool : this.tools) {
            if (tool.path("name").asString().equals(name)) {
                return true;
            }
        }
        return false;
    }

    private JsonNode exampleFor(JsonNode params) {
        for (JsonNode example : this.examples) {
            boolean sameCustomer = example.path("customer").isNumber()
                    ? example.path("customer").asInt() == customerOf(params).asInt(-1) : customerOf(params).isMissingNode();
            if (sameCustomer && example.path("name").equals(params.path("name"))
                    && example.path("arguments").equals(params.path("arguments"))) {
                return example;
            }
        }
        return null;
    }

    private static JsonNode read(String file) {
        try {
            return ModelWire.JSON.readTree(Files.readString(CONTRACT.resolve(file)));
        }
        catch (IOException failed) {
            throw new UncheckedIOException(failed);
        }
    }

}
