package mobile.nimbus.assistant.assist;

/**
 * A tool says no. The message is written for the model to read, and it will be sent to the
 * provider, so it holds nothing we would not put in a prompt.
 */
public class ToolRefusal extends RuntimeException {

    public ToolRefusal(String messageForTheModel) {
        super(messageForTheModel);
    }
}
