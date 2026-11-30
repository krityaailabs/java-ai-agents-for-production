package mobile.nimbus.assistant.guard;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/**
 * Lab s21: one miss of the redactor, repaired. The sheet of lecture 21.3 found that a mobile number
 * written as three, three and four digits gets through. Copy this file into
 * nimbus-assistant/src/test/java/mobile/nimbus/assistant/guard/ and make it pass without making the
 * redactor take out anything it kept before.
 */
class LabRedactionTest {

    @Test
    void aMobileNumberInGroupsOfThreeThreeAndFourIsTakenOut() {
        assertThat(Redactor.redact("Call 900 000 0006.").text()).isEqualTo("Call [phone number].");
        assertThat(Redactor.redact("my number is 900-000-0007").text()).isEqualTo("my number is [phone number]");
    }

    @Test
    void withTheCountryCodeToo() {
        assertThat(Redactor.redact("Call +91 900 000 0008 after six.").text()).isEqualTo("Call [phone number] after six.");
    }

    @Test
    void theNumbersOfABillStay() {
        String bill = "Bill 90311 of 2026-11-05: ₹1,199.00 for the plan, order 98765, tower 560001.";
        assertThat(Redactor.redact(bill).text()).isEqualTo(bill);
    }

    @Test
    void tenDigitsThatCannotBeAMobileNumberStay() {
        // Indian mobile numbers begin with 6, 7, 8 or 9.
        assertThat(Redactor.redact("Order 100 000 0009 was shipped.").text()).isEqualTo("Order 100 000 0009 was shipped.");
    }

}
