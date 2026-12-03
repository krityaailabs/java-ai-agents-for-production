package mobile.nimbus.lines;

import java.time.LocalDate;

/**
 * A customer's line, in the words that the assistants of this company use. Nothing in here is
 * a word of the systems behind: no MSISDN, no status letter, no code of theirs.
 *
 * @param numberEnding the last four digits of the phone number. The whole number stays behind:
 * whoever asks about a line has it already, and whoever has not should not get it from us.
 * @param state whether the line can be used
 * @param reason why a barred line is barred. NONE for a line that is not barred.
 * @param since the day a barred line was barred, when that may be said. Otherwise null.
 */
public record Line(String numberEnding, State state, Reason reason, LocalDate since) {

    public enum State {

        /** Calls, messages and data work. */
        WORKING,

        /** The network refuses the line. The account is still open. */
        BARRED,

        /** The account was closed. There is no line any more, whatever the network still says. */
        CLOSED

    }

    public enum Reason {

        /** The line is not barred. */
        NONE,

        /** A bill was not paid in time. Paying it lifts the bar. */
        UNPAID_BILL,

        /** The customer reported the phone or the SIM card lost or stolen. */
        REPORTED_LOST,

        /** The customer asked for the bar. */
        OWN_REQUEST,

        /** There is a reason, and only an adviser may talk about it. Neither the reason nor its date comes out. */
        ASK_AN_ADVISER,

        /** The line is barred and we cannot say why: no event, a code that nobody has explained, or no database. */
        NOT_KNOWN

    }

    /** A line that is not barred. */
    static Line of(String numberEnding, State state) {
        return new Line(numberEnding, state, Reason.NONE, null);
    }

}
