package mobile.nimbus.assistant.loop;

/**
 * A tool call that waits for a person.
 *
 * @param callId the id that the model gave the call. The decision goes back to the model under it.
 * @param tool the name of the tool
 * @param arguments what the model sent, as it sent it
 * @param checked what the tool returned when it checked the proposal. A person reads this, and the model never does.
 */
public record Proposal(String callId, String tool, String arguments, String checked) {
}
