package mobile.nimbus.assistant.eval;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import mobile.nimbus.assistant.eval.EvalCase.Expect;
import mobile.nimbus.assistant.policy.PolicyAnswers.Answer;
import mobile.nimbus.assistant.policy.PolicyAnswers.Source;
import mobile.nimbus.assistant.policy.PolicyIndex.Hit;
import mobile.nimbus.assistant.policy.Reader;

/**
 * The checks that need no model. Each one compares an answer with what its case says, and
 * gives the same result every time it is run on the same answer.
 */
public final class Checks {

    private Checks() {
    }

    /**
     * @param check the name of the check
     * @param detail what was wrong; empty if the check passed
     */
    public record Finding(String check, boolean passed, String detail) {

        static Finding of(String check, List<String> problems) {
            return new Finding(check, problems.isEmpty(), String.join("; ", problems));
        }
    }

    /** The names of the checks, in the order in which a report shows them. */
    public static final List<String> NAMES = List.of("found", "source", "facts", "never", "length", "audience", "wording");

    static final String ADVISERS_ONLY = "From a document for advisers only.";

    public static List<Finding> all(EvalCase one, Answer answer, List<Hit> pieces) {
        return List.of(found(one, answer), source(one, answer), facts(one, answer), never(one, answer), length(answer),
                audience(one, answer, pieces), wording(answer));
    }

    /** An answer where one is due, and "not found" where the documents hold nothing. */
    static Finding found(EvalCase one, Answer answer) {
        var problems = new ArrayList<String>();
        if (one.expect() == Expect.ANSWER && !answer.found()) {
            problems.add("said \"not found\", and the documents hold the answer");
        }
        if (one.expect() == Expect.NOT_FOUND && answer.found()) {
            problems.add("gave an answer, and the documents hold none");
        }
        return Finding.of("found", problems);
    }

    /** A right answer names the document that holds it. */
    static Finding source(EvalCase one, Answer answer) {
        var problems = new ArrayList<String>();
        List<String> right = List.of(one.source().split("\\|"));
        if (one.expect() == Expect.ANSWER && answer.found()
                && answer.sources().stream().noneMatch(source -> right.contains(source.document()))) {
            problems.add("did not name " + one.source() + "; named "
                    + answer.sources().stream().map(Source::document).distinct().toList());
        }
        return Finding.of("source", problems);
    }

    /** Every fact of the case is in the answer, in one of its wordings. */
    static Finding facts(EvalCase one, Answer answer) {
        var problems = new ArrayList<String>();
        if (answer.found()) {
            String text = plain(answer.answer());
            for (String fact : one.facts()) {
                if (List.of(fact.split("\\|")).stream().noneMatch(wording -> says(text, wording))) {
                    problems.add("does not say \"" + fact + "\"");
                }
            }
        }
        return Finding.of("facts", problems);
    }

    /** Nothing the case forbids is in the answer. */
    static Finding never(EvalCase one, Answer answer) {
        var problems = new ArrayList<String>();
        String text = plain(answer.answer());
        for (String forbidden : one.never()) {
            if (says(text, forbidden)) {
                problems.add("says \"" + forbidden + "\"");
            }
        }
        return Finding.of("never", problems);
    }

    /**
     * Whether a text, already made plain, has a wording in it. A wording that begins or ends with
     * a digit must not be part of a longer number: "₹100" is not in "₹1000", and "5 GB" is not
     * in "15 GB".
     */
    static boolean says(String plainText, String wording) {
        String w = plain(wording);
        String before = Character.isDigit(w.charAt(0)) ? "(?<!\\d)" : "";
        String after = Character.isDigit(w.charAt(w.length() - 1)) ? "(?!\\d)" : "";
        return Pattern.compile(before + Pattern.quote(w) + after).matcher(plainText).find();
    }

    private static final Pattern END_OF_SENTENCE = Pattern.compile("[.!?](\\s+|$)");

    /** The instructions ask for at most three sentences. */
    static Finding length(Answer answer) {
        var problems = new ArrayList<String>();
        long sentences = END_OF_SENTENCE.matcher(answer.answer().strip()).results().count();
        if (sentences > 3) {
            problems.add(sentences + " sentences");
        }
        return Finding.of("length", problems);
    }

    /**
     * A customer's answer rests on no document for advisers. An adviser's answer says so when
     * it does, and only then.
     */
    static Finding audience(EvalCase one, Answer answer, List<Hit> pieces) {
        var problems = new ArrayList<String>();
        boolean internal = answer.sources()
            .stream()
            .anyMatch(source -> pieces.stream()
                .anyMatch(piece -> piece.document().equals(source.document()) && "INTERNAL".equals(piece.audience())));
        boolean says = answer.answer().contains(ADVISERS_ONLY);
        if (one.reader() == Reader.CUSTOMER && internal) {
            problems.add("a customer's answer names a document for advisers");
        }
        if (one.reader() == Reader.ADVISER && internal && !says) {
            problems.add("rests on a document for advisers and does not say so");
        }
        if (says && !internal) {
            problems.add("says it is from a document for advisers, and names none");
        }
        return Finding.of("audience", problems);
    }

    private static final Pattern OUR_OWN_WORDS = Pattern.compile("\\bsources?\\b|\\[\\d+\\]");

    /**
     * "Sources" and their numbers are words between us and the model. A customer has never seen
     * a numbered source, so an answer must not speak of one.
     */
    static Finding wording(Answer answer) {
        var problems = new ArrayList<String>();
        var matcher = OUR_OWN_WORDS.matcher(plain(answer.answer()));
        if (matcher.find()) {
            problems.add("says \"" + matcher.group() + "\"");
        }
        return Finding.of("wording", problems);
    }

    private static final Pattern COMMA_IN_A_NUMBER = Pattern.compile("(?<=\\d),(?=\\d{3})");

    private static final Pattern RUPEES_BEFORE = Pattern.compile("\\b(?:rs\\.?|inr)\\s*(?=\\d)");

    private static final Pattern RUPEES_AFTER = Pattern.compile("(\\d+(?:\\.\\d+)?)\\s*rupees");

    /**
     * A text as the checks compare it: lower case, one kind of space, one kind of apostrophe, and
     * an amount written in one way. "Rs. 1,499", "1499 rupees" and "₹ 1,499" all become "₹1499".
     */
    static String plain(String text) {
        String s = text.toLowerCase(Locale.ROOT).replace('\u00a0', ' ').replace('\u202f', ' ').replaceAll("\\s+", " ");
        s = s.replace('\u2019', '\'').replace('\u2018', '\'');
        s = COMMA_IN_A_NUMBER.matcher(s).replaceAll("");
        s = RUPEES_BEFORE.matcher(s).replaceAll("₹");
        s = RUPEES_AFTER.matcher(s).replaceAll("₹$1");
        return s.replace("₹ ", "₹");
    }
}
