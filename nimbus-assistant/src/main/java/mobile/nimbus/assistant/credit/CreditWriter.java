package mobile.nimbus.assistant.credit;

import mobile.nimbus.assistant.credit.Credits.Credit;

/**
 * Writes an approved credit into billing. This is the one thing in the whole flow that changes
 * something outside this service, and it cannot be taken back from here.
 */
@FunctionalInterface
public interface CreditWriter {

    /**
     * @throws mobile.nimbus.assistant.assist.ToolRefusal when the other side looked at the credit and said no. Nothing was written.
     * @throws RuntimeException of any other kind when no answer came, or one that cannot be read. Whether the
     *         credit was written is then not known.
     */
    void write(Credit credit);

}
