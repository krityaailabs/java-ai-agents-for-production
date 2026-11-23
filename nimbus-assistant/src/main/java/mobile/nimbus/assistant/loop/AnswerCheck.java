package mobile.nimbus.assistant.loop;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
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

    private AnswerCheck() {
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
