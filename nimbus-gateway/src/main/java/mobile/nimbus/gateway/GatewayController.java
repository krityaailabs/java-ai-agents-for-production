package mobile.nimbus.gateway;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The gateway's one endpoint, in the 2026-07-28 revision of MCP. Each host has a path of its
 * own: /hosts/selfservice/mcp. A call is routed by the header Mcp-Name, so its body is passed on
 * as it came and is never read. Only the list of tools is put together here, from the lists of
 * the servers behind.
 *
 * Which host is asking is read from its token: the name the authorization server knows it by.
 */
@RestController
public class GatewayController {

    private static final Logger log = LoggerFactory.getLogger(GatewayController.class);

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();

    private final Routes routes;

    private final Duration timeout;

    private final OwnTokens ownTokens;

    public GatewayController(Routes routes, OwnTokens ownTokens,
            @Value("${nimbus.gateway.timeout:5s}") Duration timeout) {
        this.routes = routes;
        this.ownTokens = ownTokens;
        this.timeout = timeout;
    }

    @PostMapping("/mcp")
    public ResponseEntity<String> mcp(Authentication token, @RequestHeader("Mcp-Method") String method,
            @RequestHeader(name = "Mcp-Name", required = false) String name,
            @RequestHeader("MCP-Protocol-Version") String version, @RequestBody String body) throws Exception {
        long started = System.nanoTime();
        String host = token.getName();
        ResponseEntity<String> answer = switch (method) {
            case "tools/call" -> call(host, name, version, body);
            case "tools/list" -> list(host, version, body);
            default -> refuse(body, 404, -32601, "The gateway passes on tools/list and tools/call. Not " + method);
        };
        // One line for every request, whatever became of it: who, what, where to, how it ended, how long.
        log.info("GATEWAY {} {} {} -> {} in {} ms", host, method, name == null ? "" : name, answer.getStatusCode().value(),
                (System.nanoTime() - started) / 1_000_000);
        return answer;
    }

    /** A call goes to the server that has the tool, unread. */
    private ResponseEntity<String> call(String host, String tool, String version, String body) throws Exception {
        String server = tool == null ? null : this.routes.serverOf(tool);
        if (server == null || !this.routes.allows(host, tool)) {
            // A tool this host may not use gets the answer of a tool that does not exist.
            return refuse(body, 400, -32602, "Unknown tool: " + tool);
        }
        try {
            HttpResponse<String> from = forward(server, "tools/call", tool, version, body);
            if (from.statusCode() == 401 || from.statusCode() == 403) {
                // The server behind turned the gateway itself away. That is our fault, and not the host's to read.
                log.error("GATEWAY the server of {} refused the gateway: HTTP {} {}", tool, from.statusCode(),
                        from.headers().firstValue("WWW-Authenticate").orElse(""));
                return refuse(body, 502, -32603, "The gateway is not allowed to call this tool");
            }
            return ResponseEntity.status(from.statusCode()).contentType(MediaType.APPLICATION_JSON).body(from.body());
        }
        catch (IOException down) {
            log.error("GATEWAY the server of {} at {} did not answer: {}", tool, server, down.toString());
            return refuse(body, 502, -32603, "The server that has this tool did not answer");
        }
    }

    /** The list is put together from the servers that have a tool for this host, with only the tools it may use. */
    private ResponseEntity<String> list(String host, String version, String body) throws Exception {
        ObjectNode answer = JSON.createObjectNode().put("jsonrpc", "2.0");
        answer.set("id", JSON.readTree(body).path("id"));
        ObjectNode result = answer.putObject("result");
        ArrayNode tools = result.putArray("tools");
        long ttl = Long.MAX_VALUE;
        for (String server : this.routes.serversFor(host)) {
            JsonNode listed;
            try {
                HttpResponse<String> from = forward(server, "tools/list", null, version, body);
                if (from.statusCode() != 200) {
                    throw new IOException("HTTP " + from.statusCode());
                }
                listed = JSON.readTree(from.body()).path("result");
            }
            catch (IOException down) {
                // A server that is down takes its own tools out of the list, and nobody else's.
                log.error("GATEWAY the server at {} did not answer and its tools are left out: {}", server, down.toString());
                ttl = 0;
                continue;
            }
            for (JsonNode tool : listed.path("tools")) {
                String name = tool.path("name").asString();
                if (server.equals(this.routes.serverOf(name)) && this.routes.allows(host, name)) {
                    tools.add(tool);
                }
            }
            // The whole list may be kept only for as long as the most impatient server allows.
            ttl = Math.min(ttl, listed.path("ttlMs").asLong(0));
        }
        // The list depends on who asks, so nobody may share it.
        result.put("ttlMs", ttl == Long.MAX_VALUE ? 0 : ttl).put("cacheScope", "private").put("resultType", "complete");
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(answer.toString());
    }

    /** Sends a request on with the gateway's own token. When the server wants a newer one, it is fetched, once. */
    private HttpResponse<String> forward(String server, String method, String tool, String version, String body)
            throws IOException, InterruptedException {
        HttpResponse<String> answer = send(server, method, tool, version, body, this.ownTokens.heldFor(server));
        if (answer.statusCode() == 401) {
            answer = send(server, method, tool, version, body, this.ownTokens.newFor(server));
        }
        return answer;
    }

    private HttpResponse<String> send(String server, String method, String tool, String version, String body,
            String ownToken) throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(server))
            .timeout(this.timeout)
            .header("Content-Type", "application/json")
            .header("Accept", "application/json")
            .header("MCP-Protocol-Version", version)
            .header("Mcp-Method", method)
            .POST(HttpRequest.BodyPublishers.ofString(body));
        if (tool != null) {
            request.header("Mcp-Name", tool);
        }
        if (ownToken != null) {
            // Never the token of the host: that one was issued for the gateway, and stops here.
            request.header("Authorization", "Bearer " + ownToken);
        }
        return this.http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    /** An error of the protocol, in the gateway's own words. Only here is the body of a call read: for its id. */
    private static ResponseEntity<String> refuse(String body, int status, int code, String message) {
        ObjectNode answer = JSON.createObjectNode().put("jsonrpc", "2.0");
        answer.set("id", JSON.readTree(body).path("id"));
        answer.putObject("error").put("code", code).put("message", message);
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON).body(answer.toString());
    }

}
