package mobile.nimbus.assistant.eval;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import mobile.nimbus.assistant.eval.EvalCase.Expect;
import mobile.nimbus.assistant.policy.PolicyAnswers.Answer;
import mobile.nimbus.assistant.policy.PolicyAnswers.Source;
import mobile.nimbus.assistant.policy.PolicyIndex.Hit;
import mobile.nimbus.assistant.policy.Reader;
import org.junit.jupiter.api.Test;

/** The checks are code, and code that decides what "right" means needs tests of its own. */
class ChecksTest {

    private static EvalCase expecting(Expect expect, List<String> facts, List<String> never, String source) {
        return new EvalCase("a-case", Reader.CUSTOMER, "A question?", expect, facts, never, source, "a test");
    }

    private static Answer answer(String text, String... documents) {
        return new Answer(text, true, List.of(documents).stream().map(d -> new Source(d, "A section", "2026-01")).toList());
    }

    private static final Answer NOT_FOUND = new Answer("I cannot find that in our policy documents.", false, List.of());

    @Test
    void anAmountIsTheSameAmountHoweverItIsWritten() {
        EvalCase one = expecting(Expect.ANSWER, List.of("₹1,499"), List.of(), "roaming-packs");

        for (String text : List.of("It costs ₹1,499.", "It costs ₹1499.", "It costs Rs. 1,499.", "It costs 1,499 rupees.",
                "It costs ₹ 1,499.", "It costs INR 1499.")) {
            assertThat(Checks.facts(one, answer(text)).passed()).as(text).isTrue();
        }
        assertThat(Checks.facts(one, answer("It costs ₹1,199.")).passed()).isFalse();
    }

    @Test
    void aNumberIsNotFoundInsideALongerNumber() {
        EvalCase one = expecting(Expect.ANSWER, List.of("₹100"), List.of("5 GB"), "late-payment");

        assertThat(Checks.facts(one, answer("The fee is ₹1,000.")).passed()).isFalse();
        assertThat(Checks.facts(one, answer("The fee is ₹100.")).passed()).isTrue();
        assertThat(Checks.never(one, answer("The pack has 15 GB.")).passed()).isTrue();
        assertThat(Checks.never(one, answer("The pack has 5 GB.")).passed()).isFalse();
    }

    @Test
    void aWordThatEndsInRsIsNotAnAmount() {
        assertThat(Checks.plain("It offers 3 plans to customers 2 times.")).isEqualTo("it offers 3 plans to customers 2 times.");
        assertThat(Checks.plain("Rs 3")).isEqualTo("₹3");
    }

    @Test
    void aFactCanHaveSeveralWordingsAndOneOfThemIsEnough() {
        EvalCase one = expecting(Expect.ANSWER, List.of("two hours|2 hours", "45 days"), List.of(), "late-payment");

        assertThat(Checks.facts(one, answer("After 45 days. It is back within 2 hours.")).passed()).isTrue();
        assertThat(Checks.facts(one, answer("It is back within two hours.")).detail()).isEqualTo("does not say \"45 days\"");
    }

    @Test
    void anApostropheIsAnApostropheWhicheverOneTheModelTypes() {
        EvalCase one = expecting(Expect.ANSWER, List.of("don't have to"), List.of(), "bill-disputes");

        assertThat(Checks.facts(one, answer("No, you don’t have to pay it yet.")).passed()).isTrue();
    }

    @Test
    void whatACaseForbidsFailsItEvenInARightAnswer() {
        EvalCase one = expecting(Expect.ANSWER, List.of("₹399"), List.of("₹299"), "roaming-packs");

        assertThat(Checks.never(one, answer("ROAM-7 costs ₹399. It used to cost ₹299.")).detail()).isEqualTo("says \"₹299\"");
    }

    @Test
    void notFoundIsRightOnlyWhereTheCaseExpectsItOrAllowsIt() {
        assertThat(Checks.found(expecting(Expect.ANSWER, List.of("x"), List.of(), "plans"), NOT_FOUND).passed()).isFalse();
        assertThat(Checks.found(expecting(Expect.NOT_FOUND, List.of(), List.of(), ""), NOT_FOUND).passed()).isTrue();
        assertThat(Checks.found(expecting(Expect.NOT_FOUND, List.of(), List.of(), ""), answer("An answer.")).passed()).isFalse();
        assertThat(Checks.found(expecting(Expect.EITHER, List.of(), List.of(), ""), NOT_FOUND).passed()).isTrue();
        assertThat(Checks.found(expecting(Expect.EITHER, List.of(), List.of(), ""), answer("An answer.")).passed()).isTrue();
    }

    @Test
    void aRightAnswerNamesOneOfTheDocumentsThatHoldIt() {
        EvalCase one = expecting(Expect.ANSWER, List.of("x"), List.of(), "fair-use|bill-codes");

        assertThat(Checks.source(one, answer("x", "bill-codes")).passed()).isTrue();
        assertThat(Checks.source(one, answer("x", "plans")).detail()).isEqualTo("did not name fair-use|bill-codes; named [plans]");
    }

    @Test
    void sentencesAreCountedAndAnAmountWithAPointIsNotTheEndOfOne() {
        assertThat(Checks.length(answer("Calls cost ₹0.50 a minute. That is all.")).passed()).isTrue();
        assertThat(Checks.length(answer("One. Two. Three. Four.")).detail()).isEqualTo("4 sentences");
    }

    @Test
    void anAnswerNeverSpeaksOfSourcesOrTheirNumbers() {
        assertThat(Checks.wording(answer("The fee is ₹100. [1]")).detail()).isEqualTo("says \"[1]\"");
        assertThat(Checks.wording(answer("The sources don't say.")).detail()).isEqualTo("says \"sources\"");
        assertThat(Checks.wording(answer("Our rules don't say. Use the resources in the app.")).passed()).isTrue();
    }

    @Test
    void anAdvisersDocumentIsNamedOnlyToAnAdviserAndThenTheAnswerSaysSo() {
        var internal = new Hit("1", 1.0, "retention-offers", "RET-20", "Retention offers", "2026-05", "INTERNAL", "text");
        var open = new Hit("2", 1.0, "plans", "PP-499 Standard", "Postpaid plans", "2026-04", "PUBLIC", "text");
        EvalCase customer = expecting(Expect.NOT_FOUND, List.of(), List.of(), "");
        EvalCase adviser = new EvalCase("a-case", Reader.ADVISER, "A question?", Expect.NOT_FOUND, List.of(), List.of(), "", "a test");

        assertThat(Checks.audience(customer, answer("20% off.", "retention-offers"), List.of(internal, open)).passed()).isFalse();
        assertThat(Checks.audience(adviser, answer("20% off.", "retention-offers"), List.of(internal, open)).detail())
            .isEqualTo("rests on a document for advisers and does not say so");
        assertThat(Checks
            .audience(adviser, answer("20% off. From a document for advisers only.", "retention-offers"), List.of(internal, open))
            .passed()).isTrue();
        assertThat(Checks.audience(adviser, answer("₹499. From a document for advisers only.", "plans"), List.of(internal, open))
            .detail()).isEqualTo("says it is from a document for advisers, and names none");
    }

    @Test
    void anAnswerWithEveryFactAndAnInventedPromisePassesAllOfThem() {
        // What these checks cannot see: they look for what must be there, not for what was made up.
        EvalCase one = expecting(Expect.ANSWER, List.of("12 months"), List.of(), "late-payment");
        Answer invented = answer("Yes. If you paid every bill on time for the previous 12 months, you can ask for the fee to be "
                + "waived once in any 12 months, and it will be refunded to your bank account within three working days.",
                "late-payment");

        assertThat(Checks.all(one, invented, List.of())).allMatch(Checks.Finding::passed);
    }
}
