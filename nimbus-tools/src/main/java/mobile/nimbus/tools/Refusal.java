package mobile.nimbus.tools;

/**
 * A tool says no. The message is written for a model to read, and it leaves this service, so it
 * holds nothing we would not put in a prompt.
 */
public class Refusal extends RuntimeException {

    public Refusal(String messageForTheModel) {
        super(messageForTheModel);
    }

}
