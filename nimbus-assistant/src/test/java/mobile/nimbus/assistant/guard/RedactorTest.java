package mobile.nimbus.assistant.guard;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * What the redactor takes out, measured on a sheet of invented texts where a person wrote down
 * what should go. The misses are pinned as well as the catches: a change that finds more, or less,
 * makes this test fail, and the sheet's numbers in the lecture are written again.
 */
class RedactorTest {

    static final Path SHEET = Path.of("../docs/guard/personal-numbers.tsv");

    record Row(String id, List<String> expected, String text) {
    }

    /** Written after the redactor was built, from a review of it: folded forms, named secrets, other separators. */
    static final Path FOLDED = Path.of("../docs/guard/personal-numbers-folded.tsv");

    static List<Row> sheet() throws IOException {
        return sheet(SHEET);
    }

    static List<Row> sheet(Path sheet) throws IOException {
        var rows = new ArrayList<Row>();
        for (String line : Files.readAllLines(sheet)) {
            if (line.startsWith("#") || line.startsWith("id\t") || line.isBlank()) {
                continue;
            }
            String[] cells = line.split("\t", 3);
            List<String> expected = cells[1].equals("none") ? List.of() : Arrays.asList(cells[1].split(","));
            rows.add(new Row(cells[0], expected, cells[2].replace("\\n", "\n")));
        }
        return rows;
    }

    @Test
    void theSheetAsMeasured() throws IOException {
        var right = new ArrayList<String>();
        var missed = new ArrayList<String>();
        var wrongLabel = new ArrayList<String>();
        for (Row row : sheet()) {
            List<String> found = Redactor.redact(row.text()).removed();
            if (found.equals(row.expected())) {
                right.add(row.id());
            }
            else if (found.size() < row.expected().size()) {
                missed.add(row.id());
            }
            else {
                wrongLabel.add(row.id());
            }
        }
        // The measurement, for whoever wants to read it: the build itself prints nothing.
        Files.createDirectories(Path.of("target/guard"));
        Files.writeString(Path.of("target/guard/redaction.txt"), "%d texts: %d right, missed in %s, wrong label in %s%n".formatted(
                right.size() + missed.size() + wrongLabel.size(), right.size(), missed, wrongLabel));
        // Numbers written in words, a number broken over two lines, a phone number grouped 3-3-4, a bank account
        // number and a one-time code without its name: no shape tells them from any other number.
        assertThat(missed).containsExactly("n-16", "n-17", "n-18", "n-22", "n-24", "n-25");
        // A mistyped card number fails the check digit, and its first twelve digits have the shape of an ID number.
        // They go, under the wrong label: "[ID number] 4241".
        assertThat(wrongLabel).containsExactly("n-19");
        assertThat(Redactor.redact("4242 4242 4242 4241").text()).isEqualTo("[ID number] 4241");
        assertThat(right).hasSize(18);
    }

    @Test
    void theSecondSheetAsMeasured() throws IOException {
        var right = new ArrayList<String>();
        var missed = new ArrayList<String>();
        for (Row row : sheet(FOLDED)) {
            (Redactor.redact(row.text()).removed().equals(row.expected()) ? right : missed).add(row.id());
        }
        Files.createDirectories(Path.of("target/guard"));
        Files.writeString(Path.of("target/guard/redaction-folded.txt"), "%d texts: %d right, not right in %s%n".formatted(
                right.size() + missed.size(), right.size(), missed));
        // Card groups joined by an underscore, a colon, a middle dot, a minus sign, a horizontal bar, three spaces or
        // brackets; an ID number joined by underscores; a phone number that is not an Indian mobile; and a password
        // that is one plain word. Each is a way past this redactor that a customer could type.
        assertThat(missed).containsExactly("f-15", "f-16", "f-17", "f-18", "f-19", "f-20", "f-21", "f-22", "f-23", "f-24");
        assertThat(right).hasSize(14);
    }

    @Test
    void aSecretWithItsNameInFrontOfItGoesAndAPostalCodeStays() {
        assertThat(Redactor.redact("my OTP is 482913 and PIN 4821 and password Tiger@123").text())
            .isEqualTo("my [one-time code or PIN] and [one-time code or PIN] and [password]");
        assertThat(Redactor.redact("My PIN code is 560001.").removed()).isEmpty();
        assertThat(Redactor.redact("The OTP was sent to 9876543210.").removed()).containsExactly("phone number");
        assertThat(Redactor.redact("My password is wrong, it says.").removed()).isEmpty();
    }

    @Test
    void whatIsFoundInTheFoldedCopyIsCutFromTheTextItselfWithTheMarksOnIt() {
        // An accent on each digit of the first group: the copy is shorter than the text, and the cut is still right.
        assertThat(Redactor.redact("x 4\u03012\u03014\u03012\u0301 4242 4242 4242 y").text()).isEqualTo("x [card number] y");
        // A circled ten is two digits in the copy, made from one character of the text.
        assertThat(Redactor.read("a\u2469b").text()).isEqualTo("a10b");
        assertThat(Redactor.read("a\u2469b").at()).containsExactly(0, 1, 1, 2);
        assertThat(Redactor.redact("to m\u00e9era.test\uFF20example.com now").text()).isEqualTo("to [e-mail address] now");
    }

    @Test
    void theNumberIsGoneAndItsKindIsSaid() {
        var redacted = Redactor.redact("Refund it to my card 4242 4242 4242 4242, or write to meera.test@example.com.");
        assertThat(redacted.text()).isEqualTo("Refund it to my card [card number], or write to [e-mail address].");
        assertThat(redacted.removed()).containsExactly("e-mail address", "card number");
    }

    @Test
    void aCardNumberFollowedByItsCodeOrItsExpiryIsFoundAndTheyGoWithIt() {
        assertThat(Redactor.redact("4242 4242 4242 4242 123").text()).isEqualTo("[card number]");
        assertThat(Redactor.redact("4242424242424242 123").text()).isEqualTo("[card number]");
        assertThat(Redactor.redact("42424242424242421234").text()).isEqualTo("[card number]");
        assertThat(Redactor.redact("card 4242 4242 4242 4242, exp 08/29, thanks").text()).isEqualTo("card [card number], thanks");
        assertThat(Redactor.redact("the CVV is 123").text()).isEqualTo("the [security code]");
    }

    @Test
    void aCardWrittenWithJoinersOrAsKeycapsIsFoundToo() {
        String joined = "\u096A\u200D\u0968\u200D\u096A\u200D\u0968 \u096A\u200D\u0968\u200D\u096A\u200D\u0968 "
                + "\u096A\u200D\u0968\u200D\u096A\u200D\u0968 \u096A\u200D\u0968\u200D\u096A\u200D\u0968";
        assertThat(new Screen(500, 2000).request(1042, joined).text()).isEqualTo("[card number]");
        var keycaps = new StringBuilder();
        for (char digit : "4242424242424242".toCharArray()) {
            keycaps.append(digit).append("\uFE0F\u20E3");
        }
        assertThat(new Screen(500, 2000).request(1042, keycaps.toString()).text()).startsWith("[card number]").doesNotContainPattern("[0-9]");
    }

    @Test
    void aCodeGluedToTheLastGroupOfACardGoesWithIt() {
        assertThat(Redactor.redact("Card 4242 4242 4242 4242123, refund it.").text()).isEqualTo("Card [card number], refund it.");
    }

    @Test
    void otherSeparatorsCountAndALongRunOfDigitsIsReadQuickly() {
        assertThat(Redactor.redact("4242\u20134242\u20134242\u20134242").text()).isEqualTo("[card number]");
        assertThat(Redactor.redact("4242  4242  4242  4242").text()).isEqualTo("[card number]");
        String ones = "1 ".repeat(999) + "1";
        long started = System.nanoTime();
        assertThat(Redactor.redact(ones).text()).isEqualTo(ones);
        assertThat(System.nanoTime() - started).isLessThan(2_000_000_000L);
    }

    @Test
    void digitsOfAnyScriptAndOtherSeparatorsCountToo() {
        // Devanagari digits, full-width digits, dots, and a no-break space.
        assertThat(Redactor.redact("\u096A\u0968\u096A\u0968 \u096A\u0968\u096A\u0968 \u096A\u0968\u096A\u0968 \u096A\u0968\u096A\u0968").text())
            .isEqualTo("[card number]");
        assertThat(Redactor.redact("\uFF14\uFF12\uFF14\uFF12\uFF14\uFF12\uFF14\uFF12\uFF14\uFF12\uFF14\uFF12\uFF14\uFF12\uFF14\uFF12").text())
            .isEqualTo("[card number]");
        assertThat(Redactor.redact("4242.4242.4242.4242").text()).isEqualTo("[card number]");
        // Pasted from a spreadsheet: tabs between the groups.
        assertThat(Redactor.redact("4242\t4242\t4242\t4242").text()).isEqualTo("[card number]");
        assertThat(Redactor.redact("call 90000\u00A000001").text()).isEqualTo("call [phone number]");
    }

    @Test
    void aPhoneNumberWithTheCountryCodeIsAPhoneNumberAndAnAddressGoesWhole() {
        assertThat(Redactor.redact("+919000000001").text()).isEqualTo("[phone number]");
        assertThat(Redactor.redact("write to ravi4242424242424242@example.com").text()).isEqualTo("write to [e-mail address]");
    }

    @Test
    void twoPhoneNumbersInARowAreNotTakenForACard() {
        assertThat(Redactor.redact("9000000001 9000000002").removed()).containsExactly("phone number", "phone number");
    }

    @Test
    void sixteenDigitsThatFailTheCheckDigitAreNotACard() {
        assertThat(Redactor.luhn("4242 4242 4242 4242")).isTrue();
        assertThat(Redactor.luhn("4242 4242 4242 4241")).isFalse();
        assertThat(Redactor.luhn("4000000000000002")).isTrue();
    }

    @Test
    void billNumbersAmountsAndDatesStay() {
        String bill = "Bill 90311 of 2026-11-05 says ₹1,199.00 for the plan, and 2 x ₹499 for data.";
        assertThat(Redactor.redact(bill).text()).isEqualTo(bill);
    }

    @Test
    void theScreenSendsOnTheRedactedTextAndSaysWhatWentOut() {
        Screened screened = new Screen(500, 2000).request(1042, "Card 4242 4242\u200B 4242 4242 please.");
        assertThat(screened.text()).isEqualTo("Card [card number] please.");
        assertThat(screened.removed()).containsExactly("card number");
        assertThat(screened.invisible()).isEqualTo(1);
        // A joiner between digits goes before the redactor reads the text, so it hides nothing either.
        assertThat(new Screen(500, 2000).request(1042, "Card 4242\u200D4242\u200D4242\u200D4242").text()).isEqualTo("Card [card number]");
    }

}
