package mobile.nimbus.assistant.letters;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import mobile.nimbus.assistant.letters.TriageReply.Team;

/**
 * What the route gets back for one letter: the model's reply after our check.
 *
 * @param customerId null when the letter has no number that the model could copy
 * @param dropped what the check took out of the model's reply, and why
 */
public record Triage(String letterId, Team team, Integer customerId, Integer billId, String question, List<String> dropped) {

    /**
     * A number is kept only when it stands in the letter as a whole number. The model is told to
     * copy numbers; this is how we know that it did.
     */
    static Triage checked(String letterId, String letter, TriageReply reply) {
        List<String> dropped = new ArrayList<>();
        Integer customer = number("customerId", reply.customerId(), letter, dropped);
        Integer bill = number("billId", reply.billId(), letter, dropped);
        String question = reply.question() == null ? "" : reply.question().strip();
        if (reply.team() != Team.billing && !question.isEmpty()) {
            dropped.add("question: only a billing letter has one");
            question = "";
        }
        return new Triage(letterId, reply.team(), customer, bill, question, List.copyOf(dropped));
    }

    private static Integer number(String field, String written, String letter, List<String> dropped) {
        String digits = written == null ? "" : written.strip();
        if (digits.isEmpty()) {
            return null;
        }
        if (!digits.matches("\\d{1,9}") || !Pattern.compile("(?<![\\d.,])" + digits + "(?![\\d.,]\\d|\\d)").matcher(letter).find()) {
            dropped.add(field + " " + digits + ": not a number in the letter");
            return null;
        }
        return Integer.valueOf(digits);
    }
}
