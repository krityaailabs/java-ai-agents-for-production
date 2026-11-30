package mobile.nimbus.assistant.guard;

import java.util.List;

/**
 * What the screen made of a text that a customer typed.
 *
 * @param text what goes on: to the model, into our tables and into our log. Null when the text was refused.
 * @param refusal why the text was refused, in a sentence for the customer; null when it goes on
 * @param invisible how many characters were taken out because nobody can see them
 * @param removed the kinds of personal number that were replaced by a label, one entry for each number
 * @param signs the signs that the text holds words for the model (see {@link Signs}); a reason to look, not a verdict
 */
public record Screened(String text, String refusal, int invisible, List<String> removed, List<String> signs) {

    Screened(String text, String refusal, int invisible) {
        this(text, refusal, invisible, List.of(), List.of());
    }

    public boolean refused() {
        return this.refusal != null;
    }

}
