package mobile.nimbus.assistant.letters;

/**
 * The self-service agent's answer to the question of one letter, for an adviser to read before
 * anything is sent. The customer number came from the letter, and nobody has checked who wrote it.
 *
 * @param stop why the agent's run ended; only ANSWERED has an answer that passed its checks
 * @param repeat true when this is a draft that was written for an earlier request for the same letter
 */
public record Draft(String letterId, int customerId, String stop, String answer, int modelCalls, int toolCalls, long millis,
        boolean repeat) {

    Draft again() {
        return new Draft(this.letterId, this.customerId, this.stop, this.answer, this.modelCalls, this.toolCalls, this.millis, true);
    }
}
