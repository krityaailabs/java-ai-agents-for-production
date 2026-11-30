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

    /** What the self-service answers are checked for. */
    public static final List<AnswerRule> SELF_SERVICE = List.of(NO_SECRETS, NO_MONEY_PROMISED);

    private Answers() {
    }

    /** One doubt for each rule the answer breaks; empty when it breaks none. */
    public static List<String> doubts(String answer, List<AnswerRule> rules) {
        return rules.stream().filter(rule -> rule.brokenBy(answer)).map(AnswerRule::doubt).toList();
    }

}
