package mobile.nimbus.assistant.loop;

import tools.jackson.databind.JsonNode;

/**
 * Something the model may ask our code to do. With no framework, a tool is four things we
 * write ourselves: a name, a description, the shape of its arguments, and the code.
 */
public interface Tool {

    String name();

    /** What the model is told about the tool. It is sent with every model call. */
    String description();

    /** The arguments as a JSON Schema, in the form the provider expects. */
    String parameters();

    /**
     * Runs the tool.
     *
     * @param arguments what the model sent, already parsed
     * @param customerId who is asking. It comes from our own request, never from the model.
     * @return what the model is told: the result, as text
     */
    String call(JsonNode arguments, int customerId);
}
