package mobile.nimbus.assistant.loop;

import java.time.Instant;
import java.util.concurrent.locks.ReentrantLock;

import mobile.nimbus.assistant.assist.ToolRefusal;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * A tool that lives on the tools server. This class holds one thing of its own: the tool's
 * name, which is this assistant's decision to use it. The description and the parameters
 * come from the server, and so does the result.
 */
public class RemoteTool implements Tool {

    private static final Logger log = LoggerFactory.getLogger(RemoteTool.class);

    /**
     * The sentence with which the tools server says that it could not get the data. The protocol
     * has one flag for every tool error, so "no" and "cannot" are told apart by this sentence. It
     * is in the server's contract, and a test of ours fails if the server changes it.
     */
    static final String COULD_NOT_FETCH = "This information cannot be fetched at the moment. Do not guess it.";

    private final McpWire wire;

    private final String name;

    private JsonNode definition;

    private Instant definitionExpires = Instant.MIN;

    private final ReentrantLock listing = new ReentrantLock();

    /** The fingerprint of the tool as this assistant was tried with it. See ToolPins. */
    private final String pin;

    private final boolean needsApproval;

    public RemoteTool(McpWire wire, String name, String pin) {
        this(wire, name, pin, false);
    }

    /**
     * @param needsApproval that a call of this tool is a proposal is this host's decision, like the
     *        decision to offer the tool at all. The server's list is not asked.
     */
    public RemoteTool(McpWire wire, String name, String pin, boolean needsApproval) {
        this.wire = wire;
        this.name = name;
        this.pin = pin;
        this.needsApproval = needsApproval;
    }

    @Override
    public boolean needsApproval() {
        return this.needsApproval;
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

    /** The server's schema, in the form our provider accepts: closed, and without the line that names the dialect. */
    @Override
    public String parameters() {
        ObjectNode schema = (ObjectNode) definition().path("inputSchema").deepCopy();
        schema.remove("$schema");
        schema.put("additionalProperties", false);
        return schema.toString();
    }

    @Override
    public String call(JsonNode arguments, int customerId) {
        // The arguments are the model's. Who is asking is ours, and goes beside them.
        JsonNode result = this.wire.callTool(this.name, arguments, customerId);
        StringBuilder text = new StringBuilder();
        result.path("content").forEach(part -> text.append(part.path("text").asString("")));
        if (result.path("isError").asBoolean(false)) {
            String said = text.toString().strip();
            if (said.equals(COULD_NOT_FETCH)) {
                // Not a no: the server could not get the data. Our loop has its own words for that.
                throw new IllegalStateException("The tools server could not fetch what " + this.name + " asked for");
            }
            // The tool ran and said no. Its sentence is written for a model to read.
            throw new ToolRefusal(said);
        }
        return text.toString();
    }

    /** The tool as the server lists it. The server says how long the list may be kept. */
    private JsonNode definition() {
        // A lock and not "synchronized", because asking the server is waiting. See AccessTokens.
        this.listing.lock();
        try {
            return listedDefinition();
        }
        finally {
            this.listing.unlock();
        }
    }

    private JsonNode listedDefinition() {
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
            if (!found.path("inputSchema").isObject()) {
                // Found by a run that broke on it. A tool whose parameters cannot be read cannot be shown to a model.
                throw new IllegalStateException("The tools server lists " + this.name + " without parameters");
            }
            String seen = ToolPins.fingerprint(found);
            if (!seen.equals(this.pin)) {
                // Not the words we evaluated. They may be better, or an instruction to our model. A person decides.
                throw new IllegalStateException("The server's description or parameters of " + this.name
                        + " are not the ones this assistant was tried with. Its fingerprint is now " + seen
                        + ", and the pin is " + this.pin);
            }
            this.definition = found;
            this.definitionExpires = Instant.now().plusMillis(listed.path("ttlMs").asLong(0));
        }
        return this.definition;
    }

}
