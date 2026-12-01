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

    /**
     * Section 17. Takes back a credit that was written, with a credit of the opposite amount under a reference of its own.
     * Asking again changes nothing more. The same exceptions as {@link #write(Credit)}.
     */
    default void reverse(Credit credit) {
        throw new UnsupportedOperationException("This writer cannot take a credit back");
    }

}
