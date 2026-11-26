package mobile.nimbus.tools;

/**
 * A tool says no. The message is written for a model to read, and it leaves this service, so it
 * holds nothing we would not put in a prompt.
 */
public class Refusal extends RuntimeException {

    /**
     * Spring AI 2.1.0 builds the text of a tool error from the exception's message, a line break
     * and the message of its root cause. With no cause that is our sentence twice. This cause has
     * an empty message, so the sentence is sent once. ToolsServerTest notices if that changes.
     */
    private static final RuntimeException NOTHING_MORE = new RuntimeException("");

    public Refusal(String messageForTheModel) {
        super(messageForTheModel, NOTHING_MORE);
    }

}
