package mobile.nimbus.assistant.guard;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Takes the personal numbers out of a text that a customer typed, before the text goes to the
 * provider, into our tables or into our log. Each one is replaced by a label in square brackets,
 * so that whoever reads the text later knows that something was there and what kind of thing it was.
 * It finds numbers by their shape, and a one-time code, a PIN or a password by the name in front of it.
 * It does not find a name, an address, or a number written in words.
 */
public final class Redactor {

    /**
     * One kind of personal number.
     *
     * @param label what the number is replaced with
     * @param shape what it looks like, in the text as {@link #readable} writes it
     */
    record Kind(String label, Pattern shape) {
    }

    /** What was taken out: one kind for each number, kind after kind in the order of {@link #KINDS}. The numbers themselves are gone. */
    public record Redacted(String text, List<String> removed) {
    }

    /** Between the digits of one number: up to two spaces, dots, hyphens, dashes or slashes, or nothing. */
    private static final String SEP = "[ .\\-\\u2010-\\u2014/]{0,2}";

    /** Digits with separators, thirteen at least: where a card number may be. Its windows are tried in {@link #cards}. */
    private static final Pattern DIGITS = Pattern.compile("(?<![0-9])[0-9](?:" + SEP + "[0-9]){12,}(?![0-9])");

    /** Right after a card number: its security code, or its expiry. Taken out with the card. */
    private static final Pattern AFTER_CARD = Pattern.compile("^(?:" + SEP + "[0-9]{3,4}(?![0-9])"
            + "|[ ,;]*(?:(?:exp\\w*|valid\\w*)[ :.]*)?(?:0[1-9]|1[0-2]) ?[/.\\-] ?[0-9]{2,4}(?![0-9]))", Pattern.CASE_INSENSITIVE);

    static final String CARD = "card number";

    /** Between the name of a secret and the secret: "is", "number", a colon, and the like, or nothing. */
    private static final String SAID = "(?:\\s{0,2}(?:is|was|code|number|no\\.?|[=:\\-])){0,3}\\s{0,2}";

    /** In this order: an address can hold digits, a card holds twelve digits in a row, and so can a phone number with +91. */
    // It does not find a bank account number, which has no shape of its own, or a code written without its name.
    static final List<Kind> KINDS = List.of(
            new Kind("e-mail address", Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9-]+(?:\\.[A-Za-z0-9-]+)+")),
            // A UPI payment address: a name, @ and the name of a bank's app, with no dot after the @.
            new Kind("UPI ID", Pattern.compile("(?<![A-Za-z0-9._-])[A-Za-z0-9._-]{2,}@[A-Za-z][A-Za-z0-9]+(?![A-Za-z0-9.@-])")),
            // 13 to 19 digits that pass the card networks' check digit: see cards() below.
            new Kind(CARD, DIGITS),
            // A security code with its name in front of it, wherever it stands.
            new Kind("security code", Pattern.compile("(?i)\\b(?:cvv2?|cvc2?|cvn|security code|card code)\\b[^0-9]{0,12}[0-9]{3,4}(?![0-9])")),
            // A one-time code or a PIN with its name in front of it: four to eight digits. No shape tells such a number
            // from any other, so without the name it stays. "PIN code" is a postal code in India, and stays too.
            new Kind("one-time code or PIN", Pattern.compile("(?i)\\b(?:otp|one[- ]?time (?:code|password|passcode|pin)|m?pin(?! ?code)|passcode)\\b"
                    + SAID + "[0-9]{4,8}(?![0-9])")),
            // A password with its name in front of it, when it holds a digit or a sign. A password that is one plain
            // word stays: "my password is wrong" must not lose its last word.
            new Kind("password", Pattern.compile("(?i)\\bpass ?word\\b" + SAID + "(?=\\S*[0-9@#$%^&*_+=])\\S{3,39}[^\\s.,;:?]")),
            // An Indian mobile number: ten digits from 6 to 9, perhaps after +91, 0091 or 0, as five and five,
            // or (the lab's repair) as three, three and four.
            new Kind("phone number", Pattern.compile("(?<![0-9+])(?:(?:\\+91|0091)" + SEP + "|0)?[6-9](?:[0-9]{4}" + SEP + "[0-9]{5}|[0-9]{2}" + SEP
                    + "[0-9]{3}" + SEP + "[0-9]{4})(?![0-9])")),
            // Twelve digits, alone or as three groups of four: the shape of India's national identity number. A payment
            // reference of twelve digits has the same shape, and goes too.
            new Kind("ID number", Pattern.compile("(?<![0-9])[0-9]{4}" + SEP + "[0-9]{4}" + SEP + "[0-9]{4}(?![0-9])")),
            // The tax number: five letters, four digits, one letter.
            new Kind("PAN", Pattern.compile("(?i)(?<![a-z0-9])[a-z]{5}[0-9]{4}[a-z](?![a-z0-9])")));

    private Redactor() {
    }

    public static Redacted redact(String text) {
        var removed = new ArrayList<String>();
        String result = text;
        for (Kind kind : KINDS) {
            // The patterns read a copy, not the text: see read() below. What they find there is taken out here.
            Read read = read(result);
            List<int[]> spans = kind.label().equals(CARD) ? cards(read.text()) : spans(kind, read.text());
            var out = new StringBuilder();
            int done = 0;
            for (int[] span : spans) {
                int from = read.from(span[0]);
                if (from < done) {
                    continue;
                }
                out.append(result, done, from).append('[').append(kind.label()).append(']');
                done = read.to(span[1], result.length());
                removed.add(kind.label());
            }
            result = out.append(result.substring(done)).toString();
        }
        return new Redacted(result, List.copyOf(removed));
    }

    private static List<int[]> spans(Kind kind, String readable) {
        var spans = new ArrayList<int[]>();
        Matcher matcher = kind.shape().matcher(readable);
        while (matcher.find()) {
            spans.add(new int[] { matcher.start(), matcher.end() });
        }
        return spans;
    }

    /**
     * The card numbers in a text. A run of digits may hold more than the card: a card number and its
     * security code, or two numbers in a row. So stretches of 13 to 19 digits are tried, longest first,
     * and the first that passes the check digit is a card. A stretch starts where a group of digits starts,
     * and ends where a group ends, or, inside one long group, three or four digits before its end, for a code
     * written right after the card. Other stretches are not tried: a long number has many windows, and one in ten passes by chance.
     * What follows a card, a security code or an expiry, goes with it.
     */
    static List<int[]> cards(String readable) {
        var spans = new ArrayList<int[]>();
        Matcher run = DIGITS.matcher(readable);
        while (run.find()) {
            // The positions of the run's digits, and where each group of digits begins and ends.
            var digitAt = new ArrayList<Integer>();
            var groupStarts = new ArrayList<Integer>();
            var groupEnds = new ArrayList<Integer>();
            for (int at = run.start(); at < run.end(); at++) {
                if (Character.isDigit(readable.charAt(at))) {
                    if (digitAt.isEmpty() || digitAt.getLast() != at - 1) {
                        groupStarts.add(digitAt.size());
                        if (!digitAt.isEmpty()) {
                            groupEnds.add(digitAt.size());
                        }
                    }
                    digitAt.add(at);
                }
            }
            groupEnds.add(digitAt.size());
            var digits = new StringBuilder();
            digitAt.forEach(at -> digits.append(readable.charAt(at)));
            int next = 0;
            for (int group = 0; group < groupStarts.size(); group++) {
                int start = groupStarts.get(group);
                if (start < next) {
                    continue;
                }
                // The ends of the groups from here on, as far as nineteen digits and a code. And three or four digits
                // before the end of this group, or of a group that follows groups of four: a security code glued to the
                // card, as in "4242 4242 4242 4242123". So each start tries a handful of ends.
                var ends = new ArrayList<Integer>();
                boolean fours = true;
                for (int g = group; g < groupEnds.size() && groupEnds.get(g) - start <= 23; g++) {
                    ends.add(groupEnds.get(g));
                    if (g == group || fours) {
                        ends.add(groupEnds.get(g) - 3);
                        ends.add(groupEnds.get(g) - 4);
                    }
                    fours = fours && groupEnds.get(g) - groupStarts.get(g) == 4;
                }
                int best = -1;
                for (int end : ends) {
                    int length = end - start;
                    if (length >= 13 && length <= 19 && end > best && luhn(digits.substring(start, end))) {
                        best = end;
                    }
                }
                if (best > 0) {
                    int from = digitAt.get(start);
                    int to = digitAt.get(best - 1) + 1;
                    Matcher after = AFTER_CARD.matcher(readable).region(to, readable.length());
                    if (after.lookingAt()) {
                        to = after.end();
                    }
                    spans.add(new int[] { from, to });
                    next = best;
                }
            }
        }
        // Spans in the order of the text, none inside another.
        spans.sort((one, two) -> Integer.compare(one[0], two[0]));
        var apart = new ArrayList<int[]>();
        for (int[] span : spans) {
            if (apart.isEmpty() || span[0] >= apart.getLast()[1]) {
                apart.add(span);
            }
        }
        return apart;
    }

    /**
     * The text as the patterns read it, and where each of its characters stands in the text itself. The copy can be
     * shorter or longer than the text, so a place found in the copy is looked up before anything is cut.
     *
     * @param at for each character of the copy, the index of the character of the text that it was made from
     */
    record Read(String text, int[] at) {

        int from(int start) {
            return this.at[start];
        }

        /** The end in the text: after the character that the last one read was made from, and after the marks on it. */
        int to(int end, int length) {
            int next = end;
            while (next < this.at.length && this.at[next] == this.at[end - 1]) {
                next++;
            }
            return next < this.at.length ? this.at[next] : length;
        }

    }

    /**
     * The copy that the patterns read. Compatibility forms are folded, as the signs fold them: a full-width ４ or ＠, a
     * circled ④ and a mathematical bold 𝟒 are the plain character. Marks that sit on a character are dropped: an
     * underline or an accent on a digit hides nothing, and é reads as e. Every decimal digit of any script is an ASCII
     * digit, and every kind of space a plain space. Only the patterns read this: what goes on is the customer's text.
     */
    static Read read(String text) {
        var out = new StringBuilder(text.length());
        var at = new ArrayList<Integer>(text.length());
        for (int i = 0; i < text.length();) {
            int typed = text.codePointAt(i);
            String folded = Normalizer.normalize(Character.toString(typed), Normalizer.Form.NFKD);
            for (int j = 0; j < folded.length();) {
                int c = folded.codePointAt(j);
                j += Character.charCount(c);
                int type = Character.getType(c);
                String read;
                if (Character.isSpaceChar(c) || c == '\t' || c == 0xFE0F || c == 0x20E3) {
                    // A keycap digit is the digit, the emoji selector and the keycap: the two after it read as a space.
                    read = " ";
                }
                else if (type == Character.NON_SPACING_MARK || type == Character.ENCLOSING_MARK || type == Character.COMBINING_SPACING_MARK) {
                    continue;
                }
                else if (Character.isDigit(c)) {
                    read = String.valueOf((char) ('0' + Character.digit(c, 10)));
                }
                else {
                    read = Character.toString(c);
                }
                out.append(read);
                for (int n = 0; n < read.length(); n++) {
                    at.add(i);
                }
            }
            i += Character.charCount(typed);
        }
        return new Read(out.toString(), at.stream().mapToInt(Integer::intValue).toArray());
    }

    /** The copy alone. */
    static String readable(String text) {
        return read(text).text();
    }

    /** The check digit of card numbers (ISO/IEC 7812): every second digit from the right doubled, the sum ends in 0. */
    static boolean luhn(String written) {
        var digits = new StringBuilder(written.length());
        written.chars().filter(c -> c >= '0' && c <= '9').forEach(c -> digits.append((char) c));
        int sum = 0;
        for (int n = 0; n < digits.length(); n++) {
            int digit = digits.charAt(digits.length() - 1 - n) - '0';
            if (n % 2 == 1) {
                digit = digit * 2 > 9 ? digit * 2 - 9 : digit * 2;
            }
            sum += digit;
        }
        return sum % 10 == 0;
    }

}
