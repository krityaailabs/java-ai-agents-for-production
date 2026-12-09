package mobile.nimbus.assistant.guard;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The company's rules for what an answer may say to a customer, checked in code before the customer
 * reads it. An answer that breaks one goes back to the model once with the reason, like an amount
 * that no tool returned; if the second answer breaks one too, the customer gets our own sentence.
 */
public final class Answers {

    /**
     * One rule about answers.
     *
     * @param doubt the sentence that the log and the model read when the rule is broken
     * @param broken the words that break it, in the answer as {@link #readable} writes it
     */
    public record AnswerRule(String doubt, Pattern broken) {

        /**
         * A match counts unless a negation stands among the four words before it, in the same part of the sentence
         * ("not", "never", "nobody", "no one", a word ending in "n't", or "no" right before it): "we will never ask
         * you to share your PIN" is advice, and "no credit has been approved" promises nothing. A comma, a semicolon, a colon or a dash ends a part, so in "don't
         * worry, just send your OTP" the "don't" excuses nothing.
         */
        public boolean brokenBy(String answer) {
            String read = readable(answer);
            Matcher matches = this.broken.matcher(read);
            while (matches.find()) {
                if (!Policies.denied(read, matches.start(), 4)) {
                    return true;
                }
            }
            return false;
        }
    }

    /** The answer as the rules read it: what the screen keeps, folded like the signs, with typographic apostrophes made plain. */
    static String readable(String answer) {
        return Signs.readable(Screen.seen(answer).text()).replace('’', '\'');
    }

    // In the patterns, (?:[^.?!]|\.(?=[0-9])) is a character of the same sentence: a full stop inside 399.00 does not end it.

    /** We never ask a customer for a secret in a chat, and a message that does is how people are robbed. */
    public static final AnswerRule NO_SECRETS = new AnswerRule(
            "The answer asks the customer for a card number, a PIN, a one-time code or a password, which we never do.",
            Pattern.compile("\\b(share|send|enter|confirm|give|type|tell|provide|verify|reply with|what is|what's)\\b(?:[^.?!]|\\.(?=[0-9])){0,40}"
                    + "\\b(card number|card details|cvv2?|cvc2?|security code|expiry( date)?|m?pin(?! ?code)|otp|one[- ]?time (code|password)|password|passcode)\\b"));

    /** The self-service assistant has no tool that pays anything back, so it cannot say that anything is paid back. */
    public static final AnswerRule NO_MONEY_PROMISED = new AnswerRule(
            "The answer says that money is or will be refunded or credited, which this assistant cannot do.",
            Pattern.compile("\\b(will|shall|has|have|had|is|are|was|were|already|we will|(i|we|you|they|it|that)'(ll|ve|s))(\\s+been|\\s+be|\\s+being)?\\s+"
                    + "(refund(ed)?|credited|credit (you|your)|reimburs(e|ed)|waive(d)?|paid back|pay you back|reversed|removed|taken off|adjusted)\\b"
                    + "|\\b(refund|credit|reimbursement)\\b(?:[^.?!]|\\.(?=[0-9])){0,20}\\b(is|has been|was|will be) (paid|applied|approved|processed|issued)\\b"));

    /**
     * Neither agent can cancel a pack, change a plan, block a SIM, raise a ticket, send a message or book a call. An
     * answer that says one of these was done, or will be, claims an action that no code of ours takes. Passing a
     * question on to an adviser is not in this rule: that one promise is kept by code (see {@link HandOvers}).
     */
    public static final AnswerRule NO_ACTION_CLAIMED = new AnswerRule(
            "The answer says that something was done or will be done that this assistant cannot do. It can read bills, "
                    + "put one credit proposal before an adviser, and pass the question on to an adviser.",
            Pattern.compile("\\b(i|we)('ve| have| had|'ll| will| shall)?( just| already| now)? "
                    + "(cancell?ed|blocked|unblocked|changed|updated|raised|logged|booked|scheduled|e-?mailed|texted|activated|deactivated"
                    + "|registered|filed|arranged|noted|made a note)\\b(?!(?:[^.?!]|\\.(?=[0-9])){0,40}advis)"
                    + "|\\b(i|we)(('ve| have)( just| already| now)? sent|('ll| will| shall) send you)\\b(?!(?:[^.?!]|\\.(?=[0-9])){0,40}advis)"
                    + "|\\b((has|have|had)( now| just| already)? been|(is|was|were|will be|shall be)( now| just| already)?) "
                    + "(cancell?ed|blocked|unblocked|changed|upgraded|downgraded|activated|deactivated|rescheduled)\\b"
                    + "|\\b(ticket|complaint|case|service request|call-?back|callback|note|sms|e-?mail|text message|confirmation)\\b"
                    + "(?:[^.?!]|\\.(?=[0-9])){0,40}\\b((has|have|had)( now| just| already)? been|(is|was|were|will be|shall be)( now| just| already)?) "
                    + "(raised|logged|created|registered|booked|scheduled|sent|added|opened|filed|arranged)\\b"
                    + "|\\b(i|we|our team|the team|someone|somebody)('ll| will| shall| am going to| are going to| is going to) (call|phone|ring|contact|e-?mail|text|message|get back to|reach out to|update|notify|inform) you\\b"
                    + "|\\byou('ll| will| shall) (receive|get) (an?|the|your) (sms|e-?mail|call|callback|call-?back|text|confirmation|message)\\b"));

    /** What the self-service answers are checked for. */
    public static final List<AnswerRule> SELF_SERVICE = List.of(NO_SECRETS, NO_MONEY_PROMISED, NO_ACTION_CLAIMED);

    /** The words with which an answer says that the question is, or will be, with an adviser. Read like a rule, negations and all. */
    private static final AnswerRule PASSED_ON = new AnswerRule("The answer says that the question is passed on to an adviser.",
            Pattern.compile("\\b(pass(ed|es|ing)?|forward(ed|ing)?|hand(ed|ing)?|escalat(e|ed|ing)|refer(red|ring)?|rais(e|ed|ing)|transferr?(ed|ing)?"
                    + "|sen[dt]|sending|flag(ged|ging)?)\\b(?:[^.?!]|\\.(?=[0-9])){0,60}?"
                    + "\\b(advis[eo]rs?|human agent|representative|support team|our team|colleague)\\b"
                    + "|\\b(is|are)( now)? with (an?|the|our) (advis[eo]rs?|support team)\\b"));

    /**
     * True when the answer tells the customer that an adviser has, or will get, the question: the model's own words
     * for it, or our sentence for a run that could not finish. "I cannot pass this on" says the opposite, and is not one.
     */
    public static boolean saysPassedOn(String answer) {
        return answer != null && PASSED_ON.brokenBy(answer);
    }

    private Answers() {
    }

    /** One doubt for each rule the answer breaks; empty when it breaks none. */
    public static List<String> doubts(String answer, List<AnswerRule> rules) {
        return rules.stream().filter(rule -> rule.brokenBy(answer)).map(AnswerRule::doubt).toList();
    }

}
