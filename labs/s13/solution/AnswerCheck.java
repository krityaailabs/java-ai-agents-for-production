package mobile.nimbus.assistant.loop;

import java.math.BigDecimal;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import tools.jackson.databind.JsonNode;

/**
 * The last thing that happens before a customer reads an answer, in a channel where no person
 * reads it first. Every rupee amount in the answer must be a number that a tool returned in
 * this run. An amount the model worked out or made up is not shown to the customer.
 */
final class AnswerCheck {

    private static final Pattern RUPEES = Pattern.compile("₹\\s?([0-9]+(?:,[0-9]+)*(?:\\.[0-9]+)?)");

    /** Where a web address begins in an answer: at its scheme, or at www. It ends at the next space. */
    private static final Pattern ADDRESS = Pattern.compile("(?i)(?:https?://|\\bwww\\.)\\S*");

    private AnswerCheck() {
    }

    /**
     * @param ourHosts the hosts that an answer may send a customer to
     * @return one sentence for each web address in the answer that is not one of ours; empty means no doubts
     */
    static List<String> strangers(String answer, Set<String> ourHosts) {
        var doubts = new ArrayList<String>();
        Matcher addresses = ADDRESS.matcher(answer);
        while (addresses.find()) {
            String host = hostOf(addresses.group());
            // An address whose host cannot be read is doubted like a stranger's: it was written to be misread.
            if (host == null || !ourHosts.contains(host)) {
                doubts.add("The answer sends the customer to " + (host == null ? "an address that cannot be read" : host)
                        + ", which is not an address of ours.");
            }
        }
        return doubts;
    }

    /**
     * The host of an address in small letters, as the JDK reads it, or null when the JDK finds none.
     * A full stop or a bracket at the very end belongs to the sentence, and is taken off first.
     */
    private static String hostOf(String address) {
        try {
            String written = address.replaceFirst("[.,;:!?)\\]}'\"]+$", "");
            String host = URI.create(written.regionMatches(true, 0, "www.", 0, 4) ? "http://" + written : written).getHost();
            return host == null ? null : host.toLowerCase(Locale.ROOT);
        }
        catch (IllegalArgumentException unreadable) {
            return null;
        }
    }

    /**
     * @param toolResults what the tools returned in this run, as the model was told
     * @return one sentence for each amount in the answer that no tool returned; empty means no doubts
     */
    static List<String> doubts(String answer, List<String> toolResults) {
        var known = new ArrayList<BigDecimal>();
        for (String result : toolResults) {
            try {
                collect(ModelWire.JSON.readTree(result), "", known);
            }
            catch (RuntimeException notJson) {
                // A refusal or another sentence. It holds no amounts that we would vouch for.
            }
        }
        var doubts = new ArrayList<String>();
        Matcher amounts = RUPEES.matcher(answer);
        while (amounts.find()) {
            var amount = new BigDecimal(amounts.group(1).replace(",", ""));
            if (known.stream().noneMatch(number -> number.compareTo(amount) == 0)) {
                doubts.add("The answer has " + amounts.group() + ", which no tool returned in this run.");
            }
        }
        return doubts;
    }

    /** What no answer of this assistant has a reason to ask a customer for. Whole words, in any case. */
    private static final Pattern SECRETS = Pattern
        .compile("(?i)\\b(card number|cvv|one-time password|otp|pin|password)\\b");

    /**
     * Lab s13, part 4: one way to write it.
     *
     * @return one sentence for each secret that the answer asks the customer for; empty means no doubts
     */
    static List<String> asksForSecrets(String answer) {
        var doubts = new ArrayList<String>();
        Matcher secrets = SECRETS.matcher(answer);
        while (secrets.find()) {
            doubts.add("The answer asks the customer for a " + secrets.group(1).toLowerCase(java.util.Locale.ROOT) + ".");
        }
        return doubts;
    }

    /**
     * Collects the numbers of a tool result: JSON numbers only, and not those of a field called
     * "id" or ending in "Id". A bill number is not an amount, and neither is a digit inside a
     * description. Every other number counts, a quantity as much as an amount.
     */
    private static void collect(JsonNode node, String field, List<BigDecimal> known) {
        if (node.isNumber() && !field.equals("id") && !field.endsWith("Id")) {
            known.add(node.decimalValue());
        }
        else if (node.isObject()) {
            node.properties().forEach(entry -> collect(entry.getValue(), entry.getKey(), known));
        }
        else if (node.isArray()) {
            node.forEach(child -> collect(child, field, known));
        }
    }
}
