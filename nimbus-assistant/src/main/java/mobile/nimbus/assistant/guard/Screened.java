package mobile.nimbus.assistant.guard;

/**
 * What the screen made of a text that a customer typed.
 *
 * @param text what goes on: to the model, into our tables and into our log. Null when the text was refused.
 * @param refusal why the text was refused, in a sentence for the customer; null when it goes on
 * @param invisible how many characters were taken out because nobody can see them
 */
public record Screened(String text, String refusal, int invisible) {

    public boolean refused() {
        return this.refusal != null;
    }

}
