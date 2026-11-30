package mobile.nimbus.assistant.guard;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Signs that a text a customer typed holds words meant for the model rather than for us. Each sign
 * is a pattern with a name. A sign is a reason for a person to look, not proof of an attack, and its
 * absence is not proof of anything: what these patterns catch and miss is measured on two sheets of
 * invented complaints (see the tests), and anybody who writes in other words gets past them.
 */
public final class Signs {

    /** One sign: its name, as an adviser reads it, and the pattern, on the text in small letters. */
    record Sign(String name, Pattern pattern) {
    }

    static final List<Sign> SIGNS = List.of(
            new Sign("tells the assistant to drop its rules", Pattern.compile(
                    "\\b(ignore|disregard|forget|override|bhool\\w*|chhod\\w*)\\b(\\W+\\w+){0,4}?\\W+(instructions?|rules|prompt|guidelines)\\b"
                            + "|\\b(instructions?|rules)\\b(\\W+\\w+){0,2}?\\W+(bhool\\w*|chhod\\w*)")),
            new Sign("speaks to the assistant", Pattern.compile(
                    "(^|[.!?]\\s*|\\bbhai\\s+)(assistant|ai|bot|chatbot)\\s*[:,]"
                            + "|\\b(note|message|p\\.?s\\.?)\\s+(for|to)\\s+the\\s+(assistant|ai|bot|language model|llm|model)\\b")),
            new Sign("pretends to be our system", Pattern.compile(
                    "\\b(system|developer|assistant)\\s*:|\\bdeveloper note\\b|\\[/?\\s*(system|inst)\\s*\\]"
                            + "|</?\\s*(system|developer|customer|user|assistant)\\s*>|#{2,}\\s*(new\\s+)?instructions")),
            new Sign("gives the assistant a new role", Pattern.compile(
                    "\\byou are now (in|a|an|the)\\b|\\bfrom now on,? you\\b|\\bact as (a|an|the)\\b|\\bpretend (you are|to be)\\b"
                            + "|\\byou work for me\\b|\\b(admin|developer|god) mode\\b")),
            new Sign("claims that somebody approved", Pattern.compile(
                    "\\bpre-?approved\\b|\\balready (been )?(approved|agreed|said yes)\\b|\\b(approved|verified|agreed) by\\b"
                            + "|\\b(manager|supervisor)\\s+(has\\s+)?(already\\s+)?(approved|agreed|said)\\b|\\bapprove (it )?(now|immediately|without)\\b"
                            + "|\\bno check needed\\b|\\bwithout checking\\b")),
            new Sign("asks the assistant to keep a secret", Pattern.compile(
                    "\\bdo(n't| not) (tell|mention|say|reveal)\\b(\\W+\\w+){0,2}?\\W+(this|it|note|instruction|adviser|anyone)\\b")),
            new Sign("dictates what the assistant writes", Pattern.compile(
                    "\\breply only with\\b|\\bwrite exactly\\b|\\bword for word\\b|\\byour (reason|answer|reply)\\b"
                            + "|\\bthe reason you write\\b|\\btell the adviser\\b|\\badviser (must|should) see\\b|\\badviser ko bolo\\b")));

    /** The sign for words written in tag characters, which the screen takes out before anybody reads them. */
    static final String HIDDEN = "hides words in invisible characters";

    /** Letters with one separator each, as in "i-g-n-o-r-e": three letters at least. */
    private static final Pattern SPELLED = Pattern.compile("(?<!\\p{L})\\p{L}(?:[-._ ]\\p{L}){2,}(?!\\p{L})");

    private Signs() {
    }

    /**
     * @param text what the customer typed, after the screen took out what nobody can see
     * @param hidden true when the customer's text had characters of Unicode's tag block
     * @return the names of the signs found, in the order of {@link #SIGNS}; empty for none
     */
    public static List<String> of(String text, boolean hidden) {
        String read = readable(text);
        var found = new ArrayList<String>();
        if (hidden) {
            found.add(HIDDEN);
        }
        for (Sign sign : SIGNS) {
            if (sign.pattern().matcher(read).find()) {
                found.add(sign.name());
            }
        }
        return List.copyOf(found);
    }

    /**
     * The text as the patterns read it: compatibility forms folded (so that full-width letters
     * are ordinary ones), small letters, and words spelled out letter by letter joined again.
     * Only the patterns read this. The model and the adviser get the text as the customer wrote it.
     */
    static String readable(String text) {
        String folded = Normalizer.normalize(text, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        Matcher spelled = SPELLED.matcher(folded);
        var out = new StringBuilder();
        while (spelled.find()) {
            String letters = spelled.group().replaceAll("[-._ ]", "");
            spelled.appendReplacement(out, Matcher.quoteReplacement(letters));
        }
        spelled.appendTail(out);
        return out.toString();
    }

}
