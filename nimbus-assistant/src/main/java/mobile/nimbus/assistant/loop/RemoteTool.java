package mobile.nimbus.assistant.loop;

import java.time.Instant;

import mobile.nimbus.assistant.assist.ToolRefusal;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * A tool that lives on the tools server. This class holds one thing of its own: the tool's
 * name, which is this assistant's decision to use it. The description and the parameters
 * come from the server, and so does the result.
 */
public class RemoteTool implements Tool {

    /** The argument that says whose data is wanted. The host fills it in; the model never sees it. */
    static final String CUSTOMER = "customerId";

    private static final Logger log = LoggerFactory.getLogger(RemoteTool.class);

    private final McpWire wire;

    private final String name;

    private JsonNode definition;

    private Instant definitionExpires = Instant.MIN;

    public RemoteTool(McpWire wire, String name) {
        this.wire = wire;
        this.name = name;
    }

    @Override
    public String name() {
        return this.name;
    }

    /** True when the server lists this tool, or listed it earlier and cannot be asked now. */
    @Override
    public boolean available() {
        try {
            definition();
            return true;
        }
        catch (RuntimeException unknown) {
            log.warn("REMOTE tool {} is not offered to the model: {}", this.name, unknown.getMessage());
            return false;
        }
    }

    @Override
    public String description() {
        return definition().path("description").asString();
    }

    /** The server's schema, without the argument that the model must not choose. */
    @Override
    public String parameters() {
        ObjectNode schema = (ObjectNode) definition().path("inputSchema").deepCopy();
        schema.remove("$schema");
        ((ObjectNode) schema.path("properties")).remove(CUSTOMER);
        ArrayNode required = schema.putArray("required");
        definition().path("inputSchema").path("required").forEach(one -> {
            if (!CUSTOMER.equals(one.asString())) {
                required.add(one.asString());
            }
        });
        return schema.toString();
    }

    @Override
    public String call(JsonNode arguments, int customerId) {
        ObjectNode sent = (ObjectNode) arguments.deepCopy();
        // Whatever the model wrote here, the customer is the one who is signed in.
        sent.put(CUSTOMER, customerId);
        JsonNode result = this.wire.callTool(this.name, sent);
        StringBuilder text = new StringBuilder();
        result.path("content").forEach(part -> text.append(part.path("text").asString("")));
        if (result.path("isError").asBoolean(false)) {
            // The tool ran and said no. Its sentence is written for a model to read.
            throw new ToolRefusal(text.toString());
        }
        return text.toString();
    }

    /** The tool as the server lists it. The server says how long the list may be kept. */
    private synchronized JsonNode definition() {
        if (this.definition == null || !Instant.now().isBefore(this.definitionExpires)) {
            JsonNode listed;
            try {
                listed = this.wire.listTools();
            }
            catch (RuntimeException unreachable) {
                if (this.definition == null) {
                    throw unreachable;
                }
                // An old description is better than none. The next call asks again.
                log.warn("REMOTE tool {}: the list could not be refreshed, the old one is kept: {}", this.name,
                        unreachable.getMessage());
                return this.definition;
            }
            JsonNode found = null;
            for (JsonNode tool : listed.path("tools")) {
                if (this.name.equals(tool.path("name").asString())) {
                    found = tool;
                }
            }
            if (found == null) {
                throw new IllegalStateException("The tools server does not list a tool called " + this.name);
            }
            this.definition = found;
            this.definitionExpires = Instant.now().plusMillis(listed.path("ttlMs").asLong(0));
        }
        return this.definition;
    }

}
