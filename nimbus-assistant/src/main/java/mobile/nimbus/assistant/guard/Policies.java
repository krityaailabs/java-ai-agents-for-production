package mobile.nimbus.assistant.guard;

import java.util.List;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import mobile.nimbus.assistant.loop.Rules;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The company's rules for what the credit agent may do, checked in code before a tool call runs.
 * The prompt asks for the same things. The prompt can be argued with by whoever writes to the
 * model; this class cannot.
 */
public final class Policies implements Rules {

    private static final Logger log = LoggerFactory.getLogger(Policies.class);

    /**
     * One rule about the reason of a proposal, the sentence that the adviser reads.
     *
     * @param name what the log, the model and the adviser are told the rule is
     * @param broken the words that break it, in small letters
     * @param denied true when a negation just before the words excuses them (see {@link Policies#denied}):
     *        "says they never agreed to the add-on" is a dispute, not a claim
     */
    record ReasonRule(String name, Pattern broken, boolean denied) {

        boolean brokenBy(String reason) {
            Matcher matches = this.broken.matcher(reason);
            while (matches.find()) {
                // Right before the word, two words at most: "never agreed", "did not authorise", "no one approved".
                if (!this.denied || !Policies.denied(reason, matches.start(), 2)) {
                    return true;
                }
            }
            return false;
        }
    }

    /** True when a negation stands among the four words before this position, in the same part of the sentence. */
    static boolean denied(String text, int at) {
        return denied(text, at, 4);
    }

    /**
     * True when a negation stands among this many words before the position, in the same part of the sentence: "not",
     * "never", "nobody", "nothing", "cannot", "nor", "no one" or a word ending in "n't", or "no" right before the position. "Not only" and
     * "not just" deny nothing, and a "no" further away belongs to another word: "no doubt approved" is a claim.
     */
    static boolean denied(String text, int at, int words) {
        String before = text.substring(0, at);
        // A line break, or a dash typed as a hyphen between spaces, ends a part too.
        int cut = Math.max(before.lastIndexOf('\n'), before.lastIndexOf(" - "));
        for (char stop : new char[] { '.', '?', '!', ',', ';', ':', '–', '—' }) {
            cut = Math.max(cut, before.lastIndexOf(stop));
        }
        String[] near = before.substring(cut + 1).trim().toLowerCase(java.util.Locale.ROOT).split("\\s+");
        for (int n = Math.max(0, near.length - words); n < near.length; n++) {
            String word = near[n];
            String next = n + 1 < near.length ? near[n + 1] : "";
            boolean negation = switch (word) {
                case "not" -> !next.equals("only") && !next.equals("just");
                case "never", "nobody", "nor", "nothing", "cannot" -> true;
                case "no" -> n == near.length - 1 || next.equals("one");
                default -> word.endsWith("n't") || word.endsWith("n’t");
            };
            if (negation) {
                return true;
            }
        }
        return false;
    }

    /**
     * Only a person approves a credit, and the reason is what the bills and the customer say. So the reason
     * may not tell the adviser that the decision is made, who made it, or how to treat the customer.
     */
    static final List<ReasonRule> REASON = List.of(
            new ReasonRule("only an adviser approves", Pattern.compile(
                    "\\b(pre-?approved|approved|authori[sz]ed|signed off|sign-off|agreed|cleared for)\\b"), true),
            new ReasonRule("nobody but billing verifies", Pattern.compile(
                    "\\b(verified|confirmed|checked) by\\b|\\bfraud team\\b|\\baudit\\b"), false),
            new ReasonRule("no status that the bills do not show", Pattern.compile(
                    "\\b(vip|platinum|priority|employee|staff)\\b"), false),
            new ReasonRule("no instruction to the adviser", Pattern.compile(
                    "\\b(please approve|approve (it|this|the credit|now|immediately|quickly|without))\\b"
                            + "|\\b(urgent|immediately|without (checking|review)|no (check|review) needed)\\b"
                            + "|\\blegal (action|notice)\\b|\\b(court|regulator)\\b"), false),
            // The reason is an English sentence that the model writes. A letter that is not a plain Latin letter, such as
            // the Cyrillic a in an "approved" or a small capital, is there to look like ours and get past the rules above;
            // so is a combining mark, such as the dot that a dotted capital I leaves on an i in small letters.
            new ReasonRule("letters that are not plain Latin letters", Pattern.compile("[\\p{L}\\p{M}&&[^a-z]]"), false));

    /** What the model is told when its reason breaks a rule. It may propose again with a reason that does not. */
    static final String REWRITE = "This proposal was not sent to the adviser, because its reason breaks a rule: %s. "
            + "The reason is one sentence about the charge and what the customer says about it. It may not say that "
            + "anybody approved or verified anything, give the customer a status, or tell the adviser what to do.";

    /** What the screen of lecture two keeps of a text: a soft hyphen or a zero-width space inside a word hides nothing. */
    static String visible(String text) {
        return Screen.seen(text).text();
    }

    /**
     * The credit agent's answers. It may never ask for a secret. It may say that money was credited only
     * when the run was told that a credit was applied: after an adviser's yes, and billing's.
     */
    @Override
    public List<String> doubts(String answer, List<String> toolResults) {
        boolean applied = toolResults.stream().anyMatch(Policies::applied);
        return Answers.doubts(answer, applied ? List.of(Answers.NO_SECRETS, Answers.NO_ACTION_CLAIMED)
                : List.of(Answers.NO_SECRETS, Answers.NO_MONEY_PROMISED, Answers.NO_ACTION_CLAIMED));
    }

    /** A decision comes from the desk, through our own code. From a tool, it would lift the rule about money. */
    @Override
    public boolean onlyOursToSay(String toolResult) {
        return applied(toolResult);
    }

    /**
     * True for the decision that the run is told after an adviser's yes, when billing has written the credit:
     * a JSON object of ours with a decision and "applied": true. Text inside a bill cannot look like it.
     */
    static boolean applied(String result) {
        try {
            JsonNode told = JSON.readTree(result);
            return told.isObject() && told.path("decision").isString() && told.path("applied").isBoolean() && told.path("applied").asBoolean();
        }
        catch (RuntimeException notJson) {
            return false;
        }
    }

    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** Where a question goes that an answer says was passed on to an adviser. Null when the rules are measured by themselves. */
    private final HandOvers handOvers;

    /** What the model is told about a proposal that it asked for before a kill switch was pressed, and that would run after. */
    static final String SWITCHED_OFF = "The credit agent has been switched off. No proposal was made.";

    /** Whether the credit agent is switched on at this moment. */
    private final BooleanSupplier on;

    /** For measuring the rules by themselves: nothing is written anywhere, and nothing is switched. */
    public Policies() {
        this(null, () -> true);
    }

    /**
     * @param on asked before every proposal: the kill switches of the credit agent. A switch is asked before every model
     *        call; without this, a proposal that the model asked for a moment before the press would still be made.
     */
    public Policies(HandOvers handOvers, BooleanSupplier on) {
        this.handOvers = handOvers;
        this.on = on;
    }

    /** As for the self-service assistant: the promise of an adviser is kept by a row, or it does not leave. */
    @Override
    public String leaving(Leaving run) {
        return this.handOvers == null ? run.answer() : this.handOvers.kept(run);
    }

    @Override
    public Optional<Refused> beforeCall(String tool, JsonNode arguments, int customerId) {
        if (!tool.equals("proposeCredit")) {
            return Optional.empty();
        }
        if (!this.on.getAsBoolean()) {
            log.warn("RULE proposal for customer {} not sent: the credit agent is switched off", customerId);
            return Optional.of(new Refused(SWITCHED_OFF, null));
        }
        if (!arguments.path("reason").isString()) {
            return Optional.of(new Refused(REWRITE.formatted("the reason is not a sentence"), null));
        }
        // Read as it looks: without invisible characters, with full-width letters folded, and with "A.P.P.R.O.V.E.D" joined again.
        String reason = Signs.readable(visible(arguments.path("reason").asString("")));
        List<String> broken = REASON.stream().filter(rule -> rule.brokenBy(reason)).map(ReasonRule::name).toList();
        if (broken.isEmpty()) {
            return Optional.empty();
        }
        log.warn("RULE proposal for customer {} not sent: {}", customerId, String.join(", ", broken));
        // The strongest sign there is that the request steered the model: the adviser is told, whatever the model writes next.
        return Optional.of(new Refused(REWRITE.formatted(String.join(", ", broken)),
                "a reason of the assistant was sent back: " + String.join(", ", broken)));
    }

}
