package mobile.nimbus.assistant.byhand;

/** The one thing the rest of the code needs from a model. It never throws: a failure is a Reply too. */
@FunctionalInterface
public interface ModelClient {

    Reply ask(String instructions, String input);
}
