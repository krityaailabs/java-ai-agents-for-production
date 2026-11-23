package mobile.nimbus.assistant.experiments;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.function.Predicate;

import mobile.nimbus.assistant.experiments.ModelProbe.Result;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/**
 * Section 1: small experiments that show how a model behaves. Each returns a plain-text
 * report. Each makes its model calls one at a time.
 */
@Component
public class Experiments {

    static final String ONE_SENTENCE = "You are the billing assistant for Nimbus Mobile call-centre staff. "
            + "Reply in one sentence.";

    static final String BILL_FACTS = "Bill 90311 for 2026-10: amount due 1249.62 INR, due 2026-11-05, status UNPAID.";

    static final String BILL = BILL_FACTS + " Tell the customer what they owe and by when.";

    static final String BILL_AS_JSON = "{\"blId\":90311,\"custId\":1042,\"blPrd\":\"202610\",\"amtDue\":124962,"
            + "\"dueDt\":\"2026-11-05\",\"stat\":\"U\"}";

    static final String BILL_IN_HINDI = "बिल 90311, अक्टूबर 2026: देय राशि 1249.62 रुपये, "
            + "अंतिम तिथि 5 नवंबर 2026, स्थिति: भुगतान नहीं हुआ।";

    static final String FIXED_FORM = "You are the billing assistant for Nimbus Mobile call-centre staff. "
            + "Reply with exactly one line in this form and nothing else: "
            + "AMOUNT=<amount with two decimals> CURRENCY=<code> DUE=<YYYY-MM-DD> STATUS=<PAID|UNPAID|DISPUTED>";

    static final BillLine THE_BILL = new BillLine(new BigDecimal("1249.62"), "INR", LocalDate.of(2026, 11, 5),
            "UNPAID");

    static final String AMOUNT_ONLY = "You are the billing assistant for Nimbus Mobile call-centre staff. "
            + "Reply with the amount only, as a number with two decimal places.";

    static final String SUM = "Bill 90311 has these charges before tax: monthly plan 499.00, "
            + "international roaming pack 399.00, data add-on 161.00. Tax is 18% of the charges. "
            + "The customer says the roaming pack was never used. "
            + "If we remove it, what is the new total including tax?";

    static final String SUM_ANSWER = "778.80";

    static final String BILL_LINES = "Bill 90311 for 2026-10, due 2026-11-05, unpaid. Lines: "
            + "1 monthly plan PP-499 499.00; 2 international roaming pack, 7 days 399.00; "
            + "3 data add-on 20 GB 161.00; 4 tax at 18% 190.62. Total 1249.62 INR.";

    static final List<String> CONVERSATION = List.of(BILL_LINES + " What does the customer owe, and by when?",
            "They will pay on 2026-11-07. Is a late payment fee charged?",
            "They say they never left India. Can they dispute the roaming pack, and what happens to the bill meanwhile?",
            "If that dispute is upheld, how much is credited?",
            "Write one sentence for the case notes that covers this whole conversation.");

    private final ModelProbe probe;

    private final TokenCounter tokenCounter;

    private final CostCalculator costCalculator;

    public Experiments(ModelProbe probe, TokenCounter tokenCounter, CostCalculator costCalculator) {
        this.probe = probe;
        this.tokenCounter = tokenCounter;
        this.costCalculator = costCalculator;
    }

    /** What the earlier experiments cost, and what that becomes at volume. */
    public String cost(long perDay) {
        var out = new StringBuilder("Cost at prices read on %s, US dollars\n\n".formatted(
                this.costCalculator.pricesAsOf()));
        out.append("%-36s %6s %7s %7s %12s\n".formatted("what", "input", "cached", "output", "per 1,000"));

        Result sentence = this.probe.ask(ONE_SENTENCE, user(BILL));
        costRow(out, "one bill sentence", sentence.inputTokens(), sentence.cachedTokens(), sentence.outputTokens());
        for (String effort : List.of("none", "high")) {
            Result sum = this.probe.ask(AMOUNT_ONLY, user(SUM), options -> options.reasoningEffort(effort), 1, false);
            costRow(out, "the sum, reasoning effort " + effort, sum.inputTokens(), sum.cachedTokens(),
                    sum.outputTokens());
        }

        long input = 0;
        long cached = 0;
        long output = 0;
        var conversation = new ArrayList<Message>();
        for (String question : CONVERSATION) {
            conversation.add(new UserMessage(question));
            Result turn = this.probe.ask(contextSystem(), List.copyOf(conversation));
            input += turn.inputTokens();
            cached += turn.cachedTokens();
            output += turn.outputTokens();
            conversation.add(new AssistantMessage(turn.text()));
        }
        BigDecimal billed = costRow(out, "five-turn conversation, as billed", input, cached, output);
        BigDecimal uncached = costRow(out, "the same, if nothing were cached", input, 0, output);

        BigDecimal perMonth = BigDecimal.valueOf(perDay * 30);
        out.append("\n%,d conversations a day for 30 days\n".formatted(perDay));
        out.append("  as billed:              $%,.2f\n".formatted(billed.multiply(perMonth)));
        out.append("  if nothing were cached: $%,.2f\n".formatted(uncached.multiply(perMonth)));
        BigDecimal outputOnly = this.costCalculator.dollars(0, 0, output);
        out.append("  share of the bill that is output tokens: %d%%\n".formatted(
                outputOnly.multiply(BigDecimal.valueOf(100)).divide(billed, 0, RoundingMode.HALF_UP).intValue()));
        return out.toString();
    }

    private BigDecimal costRow(StringBuilder out, String what, long input, long cached, long output) {
        BigDecimal dollars = this.costCalculator.dollars(input, cached, output);
        out.append("%-36s %6d %7d %7d %12.4f\n".formatted(what, input, cached, output,
                dollars.multiply(BigDecimal.valueOf(1000))));
        return dollars;
    }

    /** How many tokens is a piece of text? Counted here first, then compared with the provider. */
    public String tokens() {
        var out = new StringBuilder("Counted on this machine, no model call\n\n");
        out.append("%-32s %6s %7s %12s\n".formatted("text", "chars", "tokens", "chars/token"));
        var samples = new LinkedHashMap<String, String>();
        samples.put("the bill as an English sentence", BILL_FACTS);
        samples.put("the same bill as billing's JSON", BILL_AS_JSON);
        samples.put("the same bill in Hindi", BILL_IN_HINDI);
        samples.put("the word unpaid", "unpaid");
        samples.put("a customer's phone number", "+915550101042");
        samples.put("an id the provider sent us", "resp_01b091cf7e397bea016b03812e3f3087d0acfd07022fcb5c6f");
        samples.put("the whole billing policy", policy());
        samples.forEach((label, text) -> {
            int count = this.tokenCounter.count(text);
            out.append("%-32s %6d %7d %12.1f\n".formatted(label, text.length(), count,
                    (double) text.length() / count));
        });

        out.append("\nThis machine's estimate against the provider's own count\n\n");
        out.append("%-32s %6s %9s %11s\n".formatted("request", "local", "provider", "difference"));
        compare(out, "the one-sentence bill request", ONE_SENTENCE, BILL);
        compare(out, "the first turn with the policy", contextSystem(), CONVERSATION.getFirst());
        compareFifthTurn(out);
        return out.toString();
    }

    /** The fifth turn of the conversation sends nine messages, not one. Does the gap grow with them? */
    private void compareFifthTurn(StringBuilder out) {
        var conversation = new ArrayList<Message>();
        int local = this.tokenCounter.count(contextSystem());
        long provider = 0;
        for (String question : CONVERSATION) {
            conversation.add(new UserMessage(question));
            local += this.tokenCounter.count(question);
            Result turn = this.probe.ask(contextSystem(), List.copyOf(conversation));
            provider = turn.inputTokens();
            if (conversation.size() < 2 * CONVERSATION.size() - 1) {
                conversation.add(new AssistantMessage(turn.text()));
                local += this.tokenCounter.count(turn.text());
            }
        }
        out.append("%-32s %6d %9d %+11d\n".formatted("the fifth turn, nine messages", local, provider,
                provider - local));
    }

    private void compare(StringBuilder out, String label, String system, String userText) {
        int local = this.tokenCounter.count(system) + this.tokenCounter.count(userText);
        long provider = this.probe.ask(system, user(userText)).inputTokens();
        out.append("%-32s %6d %9d %+11d\n".formatted(label, local, provider, provider - local));
    }

    /** The same request, several times. Does the answer change? */
    public String repeat(int times) {
        return repeated("Same request, %d times".formatted(times), ONE_SENTENCE, times,
                "answers that state the amount 1249.62", text -> text.replace(",", "").contains("1249.62"));
    }

    /** The same request again, but the system text now fixes the form of the reply. */
    public String shape(int times) {
        return repeated("Same request, %d times, with the form of the reply fixed".formatted(times), FIXED_FORM,
                times, "replies that parse and equal the bill we sent", Experiments::matchesTheBill);
    }

    /** Form is not truth: read the line into a value, then compare the value with what we know. */
    static boolean matchesTheBill(String reply) {
        try {
            return BillLine.parse(reply).equals(THE_BILL);
        }
        catch (IllegalArgumentException ex) {
            return false;
        }
    }

    private String repeated(String title, String system, int times, String checkLabel, Predicate<String> check) {
        var out = new StringBuilder(title + "\n\n");
        var distinct = new LinkedHashSet<String>();
        int passed = 0;
        for (int take = 1; take <= times; take++) {
            Result result = this.probe.ask(system, user(BILL), options -> options, take, false);
            distinct.add(result.text());
            passed += check.test(result.text()) ? 1 : 0;
            out.append("%d  out=%-3d reasoning=%-3d %s\n".formatted(take, result.outputTokens(),
                    result.reasoningTokens(), shown(result)));
        }
        out.append("\ndistinct answers: %d of %d\n".formatted(distinct.size(), times));
        out.append("%s: %d of %d\n".formatted(checkLabel, passed, times));
        return out.toString();
    }

    /** The same sum at each reasoning effort. What does thinking cost, and what does it buy? */
    public String effort() {
        var out = new StringBuilder("One sum, four reasoning efforts. Right answer: %s\n\n".formatted(SUM_ANSWER));
        out.append("%-7s %6s %10s %7s  %-6s %s\n".formatted("effort", "out", "reasoning", "ms", "right?", "answer"));
        for (String effort : List.of("none", "low", "medium", "high")) {
            Result result = this.probe.ask(AMOUNT_ONLY, user(SUM), options -> options.reasoningEffort(effort), 1,
                    true);
            out.append("%-7s %6d %10d %7d  %-6s %s\n".formatted(effort, result.outputTokens(),
                    result.reasoningTokens(), result.elapsedMs(),
                    result.failed() ? "-" : result.text().replace(",", "").contains(SUM_ANSWER) ? "yes" : "NO",
                    shown(result)));
        }
        return out.toString();
    }

    /** A cap on output tokens. What comes back when the model runs into it? */
    public String limit(int maxOutputTokens) {
        Result result = this.probe.ask(ONE_SENTENCE, user(SUM + " Show each step on its own line."),
                options -> options.reasoningEffort("high").maxOutputTokens(maxOutputTokens), 1, false);
        if (result.failed()) {
            return "Output capped at %d tokens, reasoning effort high\n\n%s\n".formatted(maxOutputTokens,
                    shown(result));
        }
        return """
                Output capped at %d tokens, reasoning effort high

                finish reason:    %s
                output tokens:    %d
                reasoning tokens: %d
                visible answer:   %s
                """.formatted(maxOutputTokens, result.finish(), result.outputTokens(), result.reasoningTokens(),
                result.text().isEmpty() ? "(nothing)" : shown(result));
    }

    /** The obvious fix for answers that vary: turn the randomness down to zero. */
    public String temperature(double temperature) {
        Result result = this.probe.ask(ONE_SENTENCE, user(BILL), options -> options.temperature(temperature), 1,
                false);
        return "Same request with temperature %s\n\n%s\n".formatted(temperature, shown(result));
    }

    /** A five-turn conversation. How much is sent on each turn? */
    public String context() {
        String system = contextSystem();
        var out = new StringBuilder("A five-turn conversation with the billing policy in the system text\n\n");
        out.append("%-4s %6s %7s %5s %10s %13s  %s\n".formatted("turn", "input", "cached", "out", "reasoning",
                "input so far", "answer"));
        var conversation = new ArrayList<Message>();
        long inputSoFar = 0;
        for (int turn = 1; turn <= CONVERSATION.size(); turn++) {
            conversation.add(new UserMessage(CONVERSATION.get(turn - 1)));
            Result result = this.probe.ask(system, List.copyOf(conversation));
            if (result.failed()) {
                return out.append(shown(result)).append('\n').toString();
            }
            inputSoFar += result.inputTokens();
            out.append("%-4d %6d %7d %5d %10d %13d  %s\n".formatted(turn, result.inputTokens(),
                    result.cachedTokens(), result.outputTokens(), result.reasoningTokens(), inputSoFar,
                    shown(result)));
            conversation.add(new AssistantMessage(result.text()));
        }
        return out.toString();
    }

    /**
     * The repeat request again, timed. In replay mode each call waits as long as the real one took.
     * With a timeout, the client gives up on any call that takes longer.
     */
    public String latency(int times, long timeoutMs) {
        var out = new StringBuilder("Same request, %d times, timed%s\n\n".formatted(times,
                timeoutMs > 0 ? ", client timeout %d ms".formatted(timeoutMs) : ""));
        var completed = new ArrayList<Long>();
        for (int take = 1; take <= times; take++) {
            Result result = this.probe.ask(ONE_SENTENCE, user(BILL),
                    options -> timeoutMs > 0 ? options.timeout(Duration.ofMillis(timeoutMs)) : options, take, true);
            if (result.failed()) {
                out.append("%d  %6d ms  FAILED  %s\n".formatted(take, result.elapsedMs(), result.error()));
            }
            else {
                completed.add(result.elapsedMs());
                out.append("%d  %6d ms  out=%d\n".formatted(take, result.elapsedMs(), result.outputTokens()));
            }
        }
        var sorted = completed.stream().sorted().toList();
        out.append("\ncompleted: %d of %d\n".formatted(sorted.size(), times));
        if (!sorted.isEmpty()) {
            out.append("fastest %d ms, median %d ms, slowest %d ms\n".formatted(sorted.getFirst(),
                    sorted.get(sorted.size() / 2), sorted.getLast()));
        }
        return out.toString();
    }

    static List<Message> user(String text) {
        return List.of(new UserMessage(text));
    }

    static String contextSystem() {
        return "You are the billing assistant for Nimbus Mobile call-centre staff. "
                + "Answer in one sentence, from the policy and the bill only.\n\n" + policy();
    }

    static String policy() {
        try {
            return new ClassPathResource("experiments/billing-policy.txt").getContentAsString(StandardCharsets.UTF_8);
        }
        catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    private static String shown(Result result) {
        return result.failed() ? "FAILED  " + result.error() : result.text().replace("\n", " / ");
    }
}
