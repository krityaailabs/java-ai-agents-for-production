package mobile.nimbus.assistant.loop;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * One call to the model, and nothing more: the JDK's HTTP client, a JSON library, and the
 * provider's request format written out by hand. No framework stands between this class and
 * the wire, so everything the model is sent can be read here.
 */
@Component
public class ModelWire implements Model {

    static final JsonMapper JSON = JsonMapper.builder().build();

    /**
     * @param details everything the provider said about the tokens of the call, as it said it: the
     *        cached part of the input, the cache writes, the reasoning. Null when the provider sent none.
     * @param model the model that answered, as the provider names it; null when nobody answered
     * @param tier the service tier that the provider says it used; null when nobody answered
     */
    public record Usage(int inputTokens, int outputTokens, JsonNode details, String model, String tier) {

        public Usage(int inputTokens, int outputTokens) {
            this(inputTokens, outputTokens, null, null, null);
        }
    }

    /**
     * What came back from one call.
     *
     * @param items what the model produced, exactly as it was sent. To go on with the
     *        conversation, these are sent back unchanged.
     * @param error null when the call worked; otherwise why it did not
     */
    public record Reply(int status, List<JsonNode> items, Usage usage, String error) {

        /** The status of a call that was never made, because a kill switch is off. No provider has this status. */
        static final int SWITCHED_OFF = -1;

        /** The reply to a call that a kill switch stopped before it was sent. */
        public static Reply offBySwitch() {
            return new Reply(SWITCHED_OFF, List.of(), new Usage(0, 0), "switched off");
        }

        public boolean switchedOff() {
            return this.status == SWITCHED_OFF;
        }

        public boolean failed() {
            return this.error != null;
        }

        /** The items in which the model asks for a tool. Empty when it has answered in words. */
        public List<JsonNode> toolCalls() {
            return this.items.stream().filter(item -> "function_call".equals(item.path("type").asString())).toList();
        }

        /** The words the model wrote for the reader, or an empty string. */
        public String text() {
            var text = new StringBuilder();
            for (JsonNode item : this.items) {
                if ("message".equals(item.path("type").asString())) {
                    for (JsonNode part : item.path("content")) {
                        text.append(part.path("text").asString(""));
                    }
                }
            }
            return text.toString();
        }
    }

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    private final String baseUrl;

    private final String apiKey;

    private final String model;

    private final Duration timeout;

    public ModelWire(@Value("${spring.ai.openai.base-url:https://api.openai.com/v1}") String baseUrl,
            @Value("${spring.ai.openai.api-key}") String apiKey,
            @Value("${spring.ai.openai.responses.model}") String model,
            @Value("${nimbus.loop.model-timeout:30s}") Duration timeout) {
        this.baseUrl = baseUrl;
        this.apiKey = apiKey;
        this.model = model;
        this.timeout = timeout;
    }

    /** The model that every call of this class asks for. */
    public String model() {
        return this.model;
    }

    /** A message from the person who is asking, in the provider's format. */
    public static JsonNode userMessage(String text) {
        return JSON.createObjectNode().put("role", "user").put("content", text);
    }

    /** A message from us, the people who run the model, in the middle of a conversation. */
    public static JsonNode developerMessage(String text) {
        return JSON.createObjectNode().put("role", "developer").put("content", text);
    }

    /** The result of a tool call, tied to the call by the id the model gave it. */
    public static JsonNode toolResult(String callId, String output) {
        return JSON.createObjectNode().put("type", "function_call_output").put("call_id", callId).put("output", output);
    }

    /**
     * @param instructions the system text
     * @param conversation everything said so far, oldest first: messages, the model's own
     *        items, tool results
     * @param tools the tools the model may ask for; may be empty
     */
    @Override
    public Reply call(String instructions, List<JsonNode> conversation, List<Tool> tools, Duration timeout) {
        return call(instructions, conversation, tools, timeout, Settings.AS_BEFORE);
    }

    /**
     * How a call is made, beside what it says. Section 23 chooses these by measuring.
     *
     * @param effort the reasoning effort
     * @param tier the service tier, or null for the standard one
     * @param cacheOff true to ask the provider not to cache the prompt: no breakpoint, so no cache write
     */
    public record Settings(String effort, String tier, boolean cacheOff) {

        /** What every call of this class sent before section 23. */
        public static final Settings AS_BEFORE = new Settings("low", null, false);

        /** With the provider's cache as it is by default. */
        public Settings(String effort, String tier) {
            this(effort, tier, false);
        }
    }

    public Reply call(String instructions, List<JsonNode> conversation, List<Tool> tools, Duration timeout, Settings settings) {
        ObjectNode body = JSON.createObjectNode();
        body.put("model", this.model);
        body.put("instructions", instructions);
        body.putObject("reasoning").put("effort", settings.effort());
        if (settings.tier() != null) {
            body.put("service_tier", settings.tier());
        }
        if (settings.cacheOff()) {
            // Explicit breakpoints only, and none is placed: the provider neither writes nor reads a cache.
            body.putObject("prompt_cache_options").put("mode", "explicit");
        }
        // Nothing is kept at the provider between two calls. We hold the conversation.
        body.put("store", false);
        body.putArray("include").add("reasoning.encrypted_content");
        ArrayNode input = body.putArray("input");
        conversation.forEach(input::add);
        if (!tools.isEmpty()) {
            ArrayNode offered = body.putArray("tools");
            for (Tool tool : tools) {
                ObjectNode one = offered.addObject();
                one.put("type", "function");
                one.put("name", tool.name());
                one.put("description", tool.description());
                // The provider holds the model to the schema: no missing and no extra arguments.
                one.put("strict", true);
                one.set("parameters", JSON.readTree(tool.parameters()));
            }
        }
        HttpRequest request = HttpRequest.newBuilder(URI.create(this.baseUrl + "/responses"))
            // Never longer than the caller has left, and never longer than our own limit for one call.
            .timeout(timeout.compareTo(this.timeout) < 0 ? timeout : this.timeout)
            .header("Content-Type", "application/json")
            .header("Authorization", "Bearer " + this.apiKey)
            .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)))
            .build();
        try {
            HttpResponse<String> response = this.http.send(request, HttpResponse.BodyHandlers.ofString());
            return read(response.statusCode(), response.body());
        }
        catch (IOException failed) {
            return new Reply(0, List.of(), new Usage(0, 0), failed.getClass().getSimpleName() + ": " + failed.getMessage());
        }
        catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return new Reply(0, List.of(), new Usage(0, 0), "interrupted while waiting for the model");
        }
    }

    /** What the provider sent back, read. Public since section 23: the meter reads the answers of the by-hand clients with it. */
    public static Reply read(int status, String text) {
        JsonNode body;
        try {
            body = JSON.readTree(text);
        }
        catch (RuntimeException unreadable) {
            return new Reply(status, List.of(), new Usage(0, 0), "the answer was not JSON");
        }
        var usage = new Usage(body.path("usage").path("input_tokens").asInt(0),
                body.path("usage").path("output_tokens").asInt(0), body.hasNonNull("usage") ? body.get("usage") : null,
                body.path("model").asString(null), body.path("service_tier").asString(null));
        if (status != 200 || body.hasNonNull("error")) {
            return new Reply(status, List.of(), usage, body.path("error").path("message").asString("HTTP " + status));
        }
        var items = new ArrayList<JsonNode>();
        body.path("output").forEach(items::add);
        return new Reply(status, List.copyOf(items), usage, null);
    }
}
