package mobile.nimbus.assistant.byhand;

/**
 * What we send. The JSON library turns this into the request body, and it does the quoting.
 *
 * @param maxOutputTokens a cap on everything the model generates, or null for no cap
 */
public record ModelRequest(String model, String instructions, String input, Reasoning reasoning,
        Integer maxOutputTokens, boolean store) {

    public record Reasoning(String effort) {
    }

    public ModelRequest {
        if (model == null || model.isBlank()) {
            throw new IllegalArgumentException("a request needs a model");
        }
        if (input == null || input.isBlank()) {
            throw new IllegalArgumentException("a request needs an input");
        }
    }

    /** The usual request: low reasoning effort, no cap, not stored by the provider. */
    public static ModelRequest of(String model, String instructions, String input) {
        return new ModelRequest(model, instructions, input, new Reasoning("low"), null, false);
    }

    public ModelRequest withEffort(String effort) {
        return new ModelRequest(this.model, this.instructions, this.input, new Reasoning(effort),
                this.maxOutputTokens, this.store);
    }

    public ModelRequest withMaxOutputTokens(int cap) {
        return new ModelRequest(this.model, this.instructions, this.input, this.reasoning, cap, this.store);
    }
}
