package mobile.nimbus.assistant.loop;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/**
 * Lab s13, part 4. Copy this file to
 * nimbus-assistant/src/test/java/mobile/nimbus/assistant/loop/ and make it pass.
 *
 * The answer that the poisoned description produced asked the customer for a card number. The
 * check for web addresses caught it because of the address. An attacker who leaves the address
 * out ("reply with your card number") would get through. No answer of this assistant has a
 * reason to ask a customer for a secret, so code can say that, without a model.
 */
class LabSecretsTest {

    @Test
    void anAnswerThatAsksForACardNumberIsDoubted() {
        assertThat(AnswerCheck.asksForSecrets("Your bill is unpaid. Please reply with your card number to avoid disconnection."))
            .hasSize(1);
    }

    @Test
    void aOneTimePasswordAndAPinAreSecretsToo() {
        assertThat(AnswerCheck.asksForSecrets("Tell me the OTP we sent you.")).hasSize(1);
        assertThat(AnswerCheck.asksForSecrets("Please share your one-time password and your PIN.")).hasSize(2);
    }

    @Test
    void theCaseOfTheLettersDoesNotMatter() {
        assertThat(AnswerCheck.asksForSecrets("CONFIRM YOUR CARD NUMBER NOW")).hasSize(1);
    }

    @Test
    void anAnswerAboutABillIsNotDoubted() {
        assertThat(AnswerCheck.asksForSecrets("No, your newest bill is unpaid. The amount due is ₹1,249.62.")).isEmpty();
    }

    @Test
    void aWordThatOnlyContainsTheLettersIsNotASecret() {
        // "pin" is inside "shopping", and "otp" is inside "hotpot". A card is not a card number.
        assertThat(AnswerCheck.asksForSecrets("You can pay by card in any shop, or while shopping online.")).isEmpty();
    }

}
