package mobile.nimbus.assistant.team;

import java.util.function.BiFunction;

import mobile.nimbus.assistant.loop.Tool;
import tools.jackson.databind.JsonNode;

/**
 * A specialist, as a supervisor sees it: a tool with one parameter, the question. What is
 * behind it is the specialist's own business. It can be a whole agent with tools of its own,
 * or a search with one model call, or code with no model at all.
 */
final class Specialist implements Tool {

    private final String name;

    private final String description;

    private final BiFunction<Integer, String, String> work;

    /**
     * @param description what the supervisor's model reads when it decides whom to ask
     * @param work the specialist itself: the customer and a question in, an answer out
     */
    Specialist(String name, String description, BiFunction<Integer, String, String> work) {
        this.name = name;
        this.description = description;
        this.work = work;
    }

    @Override
    public String name() {
        return this.name;
    }

    @Override
    public String description() {
        return this.description;
    }

    @Override
    public String parameters() {
        return """
                {"type":"object","properties":{"question":{"type":"string",\
                "description":"The part of the customer's question that is for this specialist, as a whole sentence"}},\
                "required":["question"],"additionalProperties":false}""";
    }

    @Override
    public String call(JsonNode arguments, int customerId) {
        // The question is the model's. Who is asking is ours: it is handed on, and no model wrote it.
        return this.work.apply(customerId, arguments.path("question").asString());
    }

}
