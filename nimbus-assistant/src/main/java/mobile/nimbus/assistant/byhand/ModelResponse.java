package mobile.nimbus.assistant.byhand;

import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * What comes back, cut down to the parts this section uses. The provider sends some forty
 * fields; the ones not named here are ignored.
 *
 * @param status completed or incomplete; null when the provider answered with an error
 * @param error set only when the provider refused the request
 */
public record ModelResponse(String id, String status, IncompleteDetails incompleteDetails, List<Item> output,
        Usage usage, ApiError error) {

    /** One entry in the output list. Its type says what it is: reasoning, message, and others. */
    public record Item(String type, List<Content> content) {

        public Item {
            content = content == null ? List.of() : List.copyOf(content);
        }
    }

    /** One part of a message. For type output_text the words are in text; for type refusal, in refusal. */
    public record Content(String type, String text, String refusal) {
    }

    public record IncompleteDetails(String reason) {
    }

    public record Usage(long inputTokens, long outputTokens, OutputTokensDetails outputTokensDetails) {
    }

    public record OutputTokensDetails(long reasoningTokens) {
    }

    public record ApiError(String message, String type, String param, String code) {
    }

    public ModelResponse {
        output = output == null ? List.of() : List.copyOf(output);
    }

    /** The words the model wrote for the reader, or an empty string. */
    public String text() {
        return this.output.stream()
            .filter(item -> "message".equals(item.type()))
            .flatMap(item -> item.content().stream())
            .filter(part -> "output_text".equals(part.type()))
            .map(Content::text)
            .collect(Collectors.joining());
    }

    /** The model's own words for declining, when it declined. */
    public Optional<String> refusal() {
        return this.output.stream()
            .flatMap(item -> item.content().stream())
            .filter(part -> "refusal".equals(part.type()))
            .map(Content::refusal)
            .findFirst();
    }
}
