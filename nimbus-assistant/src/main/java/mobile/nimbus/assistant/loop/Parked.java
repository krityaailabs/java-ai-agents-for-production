package mobile.nimbus.assistant.loop;

/**
 * A run that has stopped to wait, as the loop hands it over.
 *
 * @param runId the name of the run
 * @param customerId whose run it is
 * @param question what the customer wrote
 * @param proposal what a person has to decide on
 */
public record Parked(String runId, int customerId, String question, Proposal proposal) {
}
