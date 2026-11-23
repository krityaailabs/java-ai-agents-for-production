package mobile.nimbus.assistant.loop;

import java.time.Duration;
import java.util.List;

import mobile.nimbus.assistant.loop.ModelWire.Reply;
import tools.jackson.databind.JsonNode;

/**
 * The one thing the loop needs from a model: take the conversation, give back a reply. The
 * real one is {@link ModelWire}. A test can pass any lambda, for example a model that never
 * stops asking for tools.
 */
@FunctionalInterface
public interface Model {

    /**
     * @param timeout how long this one call may take
     */
    Reply call(String instructions, List<JsonNode> conversation, List<Tool> tools, Duration timeout);
}
