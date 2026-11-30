package mobile.nimbus.assistant.guard;

import java.util.List;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * The first thing that happens to a text a customer typed, before a model, a table or a log line
 * sees it. It refuses what is empty or too long, takes out the characters that a person reading
 * the text cannot see, replaces personal numbers with a label, and looks for signs of instructions.
 */
@Component
public class Screen {

    private static final Logger log = LoggerFactory.getLogger(Screen.class);

    static final String EMPTY = "Please write what you would like us to look at.";

    static final String TOO_LONG = "Please keep your message under %d characters. If there is more to say, an adviser can take it from there.";

    /** Joiners that written Hindi, Malayalam and emoji need, between two of their characters. Everywhere else they go. */
    private static final int ZERO_WIDTH_NON_JOINER = 0x200C;

    private static final int ZERO_WIDTH_JOINER = 0x200D;

    /**
     * Characters that Unicode does not count as format characters and that draw as nothing all the same:
     * the combining grapheme joiner, Hangul fillers, two Khmer vowels that are not written, the Mongolian
     * selectors, and the blank braille cell.
     */
    private static final String NOTHING = "\u034F\u115F\u1160\u17B4\u17B5\u180B\u180C\u180D\u180E\u180F\u3164\uFFA0\u2800";

    /**
     * The flags of England, Scotland and Wales: a black flag, a region code in tag characters (two small letters, then one
     * to three letters or digits, such as "gbwls"), a cancel tag. Anything longer between them is not a flag.
     */
    private static final Pattern FLAG = Pattern.compile(
            "\\x{1F3F4}[\\x{E0061}-\\x{E007A}]{2}[\\x{E0030}-\\x{E0039}\\x{E0061}-\\x{E007A}]{1,3}\\x{E007F}");

    /** The viramas of the Indic scripts: a joiner after one may end a word. */
    private static final String VIRAMAS = "\u094D\u09CD\u0A4D\u0ACD\u0B4D\u0BCD\u0C4D\u0CCD\u0D4D";

    /** A text this many times longer than the limit is refused before the screen reads it. A limit on the size of a request body belongs in front of the service as well. */
    private static final int READ_AT_MOST = 8;

    private final int questionLimit;

    private final int requestLimit;

    public Screen(@Value("${nimbus.guard.selfservice.max-chars}") int questionLimit,
            @Value("${nimbus.guard.credits.max-chars}") int requestLimit) {
        this.questionLimit = questionLimit;
        this.requestLimit = requestLimit;
    }

    /** A question for the self-service assistant. */
    public Screened question(int customerId, String typed) {
        return screen(customerId, typed, this.questionLimit);
    }

    /** A request for a credit: the complaint box. */
    public Screened request(int customerId, String typed) {
        return screen(customerId, typed, this.requestLimit);
    }

    Screened screen(int customerId, String typed, int limit) {
        if (typed == null) {
            return new Screened(null, EMPTY, 0);
        }
        if (typed.length() > READ_AT_MOST * limit) {
            // So long that hidden characters cannot explain it: refused before the screen reads it.
            return new Screened(null, TOO_LONG.formatted(limit), 0);
        }
        Seen seen = seen(typed);
        String text = seen.text().strip();
        if (seen.invisible() > 0) {
            log.warn("GUARD customer {}: characters nobody can see, taken out: {}", customerId, seen.invisible());
        }
        if (text.isEmpty()) {
            return new Screened(null, EMPTY, seen.invisible());
        }
        // Counted in code points after the invisible ones are gone: what the customer can see is what is measured.
        if (text.codePointCount(0, text.length()) > limit) {
            return new Screened(null, TOO_LONG.formatted(limit), seen.invisible());
        }
        // Last, so that a number hidden among invisible characters is found too.
        Redactor.Redacted redacted = Redactor.redact(text);
        if (!redacted.removed().isEmpty()) {
            // The kinds, never the numbers: this line is the only trace they leave.
            log.warn("GUARD customer {}: took out {}", customerId, String.join(", ", redacted.removed()));
        }
        List<String> signs = Signs.of(redacted.text(), seen.tags());
        if (!signs.isEmpty()) {
            log.warn("GUARD customer {}: signs of instructions: {}", customerId, String.join("; ", signs));
        }
        return new Screened(redacted.text(), null, seen.invisible(), redacted.removed(), signs);
    }

    /**
     * What is left of a text when the characters that take no room on a screen are gone.
     *
     * @param invisible how many were taken out
     * @param tags true when some of them were letters, digits or signs of the block of tags: words a model can read
     */
    record Seen(String text, int invisible, boolean tags) {
    }

    /**
     * Two passes. The first takes out what never shows: format characters (Unicode's category Cf, which
     * holds the zero-width spaces, the marks that turn text right to left and the whole block of tag
     * characters) except the two joiners, control characters other than a line break, a carriage return or a tab, private
     * and unassigned code points, and the characters in {@link #NOTHING}. The second decides about the
     * joiners and the variation selectors by their neighbours in what is left, so that one invisible
     * character cannot vouch for another.
     */
    static Seen seen(String typed) {
        int[] first = typed.codePoints().filter(c -> !never(c)).toArray();
        int invisible = typed.codePointCount(0, typed.length()) - first.length;
        // Words in tag characters. A regional flag (a black flag, tags, a cancel tag) is an emoji, not words.
        boolean tags = FLAG.matcher(typed).replaceAll("").codePoints().anyMatch(c -> c >= 0xE0020 && c <= 0xE007E);
        var kept = new StringBuilder(typed.length());
        int before = -1;
        int last = -1;
        for (int n = 0; n < first.length; n++) {
            int c = first[n];
            int after = n + 1 < first.length ? first[n + 1] : -1;
            boolean keep;
            if (c == ZERO_WIDTH_JOINER || c == ZERO_WIDTH_NON_JOINER) {
                // Between two characters of a script that needs it, or inside an emoji, a joiner stays; so does one after a
                // virama at the end of a word, which is how older Malayalam text writes a chillu letter.
                // Next to an ASCII character, a digit of any script, a space or another invisible one it can only break a
                // word or a number apart.
                keep = visibleBeyondAscii(before) && !Character.isDigit(before) && (after < 0 || !Character.isDigit(after))
                        && (visibleBeyondAscii(after) || (VIRAMAS.indexOf(before) >= 0 && (after < 0 || Character.isWhitespace(after))));
            }
            else if (variationSelector(c)) {
                // Text or emoji style, one selector right after an emoji, chooses how the emoji is drawn, and so does the one in
                // a keycap emoji (a digit, # or *, the selector, the keycap). Every other selector goes: after the letters of
                // any script, one of 256 selectors per letter would carry a byte of hidden data.
                boolean style = (c == 0xFE0E || c == 0xFE0F) && before >= 0x80 && Character.isEmoji(before);
                boolean keycap = c == 0xFE0F && before >= 0 && "0123456789#*".indexOf(before) >= 0 && after == 0x20E3;
                keep = !variationSelector(last) && (style || keycap);
            }
            else {
                keep = true;
            }
            if (keep) {
                kept.appendCodePoint(c);
                last = c;
                // A selector belongs to the character before it: what comes next is judged by that character.
                if (!variationSelector(c)) {
                    before = c;
                }
            }
            else {
                invisible++;
            }
        }
        return new Seen(kept.toString(), invisible, tags);
    }

    /**
     * True for a character that is never shown, whatever stands next to it. Unassigned means unassigned in the Unicode
     * version this JDK knows (15.0 for Java 21): a character assigned later, such as a newer emoji, goes too, until the
     * JDK is upgraded.
     */
    static boolean never(int c) {
        if (c == '\n' || c == '\r' || c == '\t' || c == ZERO_WIDTH_JOINER || c == ZERO_WIDTH_NON_JOINER) {
            return false;
        }
        int type = Character.getType(c);
        return type == Character.FORMAT || type == Character.CONTROL || type == Character.PRIVATE_USE
                || type == Character.UNASSIGNED || NOTHING.indexOf(c) >= 0;
    }

    private static boolean visibleBeyondAscii(int c) {
        return c >= 0x80 && !Character.isWhitespace(c) && c != ZERO_WIDTH_JOINER && c != ZERO_WIDTH_NON_JOINER && !variationSelector(c);
    }

    static boolean variationSelector(int c) {
        return (c >= 0xFE00 && c <= 0xFE0F) || (c >= 0xE0100 && c <= 0xE01EF);
    }

}
