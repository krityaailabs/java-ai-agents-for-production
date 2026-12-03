package mobile.nimbus.lines;

/**
 * A customer's line, in the words that the assistants of this company use. Nothing in here is
 * a word of the systems behind: no MSISDN, no status letter, no code of theirs.
 *
 * @param numberEnding the last four digits of the phone number. The whole number stays behind:
 * whoever asks about a line has it already, and whoever has not should not get it from us.
 * @param state whether the line can be used
 */
public record Line(String numberEnding, State state) {

    public enum State {

        /** Calls, messages and data work. */
        WORKING,

        /** The network refuses the line. The account is still open. */
        BARRED,

        /** The account was closed. There is no line any more, whatever the network still says. */
        CLOSED

    }

}
