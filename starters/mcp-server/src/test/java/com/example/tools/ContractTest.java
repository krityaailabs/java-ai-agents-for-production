package com.example.tools;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * The contract between this server and the hosts that use it: two files in the folder contract.
 * This test proves that the server does what the files say. Give the same two files to the
 * teams that build hosts: their tests can run against a stand-in that answers from them, and a
 * change to a tool then shows up as a change to a file that both sides read.
 *
 * To change the contract on purpose, run this test once with -Dcontract.write=true and commit
 * the files it rewrites. To add an example, add its request to calls.json with an empty result.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class ContractTest {

    static final Path CONTRACT = Path.of("contract");

    static final JsonMapper JSON = JsonMapper.builder().enable(SerializationFeature.INDENT_OUTPUT).build();

    static final boolean WRITE = Boolean.getBoolean("contract.write");

    @LocalServerPort
    int port;

    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void theToolsAreTheOnesInTheContract() throws Exception {
        JsonNode listed = post("tools/list", null, JSON.createObjectNode()).path("tools");
        Path file = CONTRACT.resolve("tools-list.json");
        if (WRITE) {
            Files.writeString(file, lines(listed));
        }

        assertThat(listed)
            .as("The tools differ from %s. If that is intended, see the comment at the top of this test.", file)
            .isEqualTo(JSON.readTree(Files.readString(file)));
    }

    @Test
    void everyExampleCallGetsTheAnswerInTheContract() throws Exception {
        Path file = CONTRACT.resolve("calls.json");
        JsonNode examples = JSON.readTree(Files.readString(file));
        for (JsonNode example : examples) {
            ObjectNode params = JSON.createObjectNode().put("name", example.path("name").asString());
            params.set("arguments", example.path("arguments"));
            JsonNode answered = withoutWhatVaries(post("tools/call", example.path("user"), params));
            if (WRITE) {
                ((ObjectNode) example).set("result", answered);
            }
            assertThat(answered)
                .as("%s%s for user %s", example.path("name").asString(), example.path("arguments"),
                        example.path("user"))
                .isEqualTo(example.path("result"));
        }
        if (WRITE) {
            Files.writeString(file, lines(examples));
        }
    }

    /** A file of the contract, with the same line endings on every operating system. */
    static String lines(JsonNode json) {
        return JSON.writeValueAsString(json).replace("\r\n", "\n") + "\n";
    }

    /** The parts of a result that are a promise: the content, the structured content and the error flag. */
    static JsonNode withoutWhatVaries(JsonNode result) {
        ObjectNode kept = JSON.createObjectNode();
        var content = kept.putArray("content");
        for (JsonNode part : result.path("content")) {
            // A refusal ends with a line break of the server's operating system. That is not part of the promise.
            content.addObject().put("type", part.path("type").asString()).put("text", part.path("text").asString().strip());
        }
        if (result.has("structuredContent")) {
            kept.set("structuredContent", result.get("structuredContent"));
        }
        kept.put("isError", result.path("isError").asBoolean());
        return kept;
    }

    private JsonNode post(String method, JsonNode user, ObjectNode params) throws Exception {
        ObjectNode meta = params.putObject("_meta");
        meta.put("io.modelcontextprotocol/protocolVersion", "2026-07-28");
        meta.putObject("io.modelcontextprotocol/clientCapabilities");
        if (user != null && user.isString()) {
            meta.put(Caller.USER, user.asString());
        }
        ObjectNode body = JSON.createObjectNode().put("jsonrpc", "2.0").put("id", 1).put("method", method);
        body.set("params", params);
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + this.port + "/mcp"))
            .header("Content-Type", "application/json")
            .header("Accept", "application/json, text/event-stream")
            .header("MCP-Protocol-Version", "2026-07-28")
            .header("Mcp-Method", method)
            .POST(HttpRequest.BodyPublishers.ofString(body.toString()));
        if (params.has("name")) {
            request.header("Mcp-Name", params.get("name").asString());
        }
        HttpResponse<String> response = this.http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return JSON.readTree(response.body()).path("result");
    }

}
