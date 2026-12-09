package mobile.nimbus.integration.letters;

/** What the agent's service drafted for one letter. Only a stop of ANSWERED has an answer that passed the agent's checks. */
public record DraftResult(String letterId, int customerId, String stop, String answer, int modelCalls, int toolCalls, long millis,
        boolean repeat) {

    /** The answer, if it is a draft for the letter that was asked about: nothing else is written beside a letter. */
    DraftResult checked(String asked) {
        if (this.stop == null || !asked.equals(this.letterId)) {
            throw new IllegalStateException("The agent's service answered with no draft for letter " + asked + ": " + this.letterId + ", " + this.stop);
        }
        return this;
    }

    /** The file an adviser opens beside the letter. */
    String forTheAdviser() {
        return "Draft for letter " + this.letterId + ", customer " + this.customerId + " as the letter says (not checked)\n"
                + "Agent: " + this.stop + ", " + this.modelCalls + " model calls, " + this.millis + " ms"
                + (this.repeat ? ", written for an earlier request" : "") + "\n\n"
                + ("ANSWERED".equals(this.stop) ? this.answer : "No draft: the agent did not answer. Write the reply yourself.") + "\n";
    }
}
