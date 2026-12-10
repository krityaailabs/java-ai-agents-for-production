package mobile.nimbus.assistant.loop;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

/** Which answers reach a customer who has nobody between them and the model. */
class AnswerCheckTest {

    static final List<String> BILLS = List.of("""
            [{"billId":90214,"period":"2026-09","amountDue":588.82,"status":"PAID"},
             {"billId":90311,"period":"2026-10","amountDue":1249.62,"status":"UNPAID",
              "lines":[{"code":"ROAM","description":"International roaming pack, 7 days","amount":399.00}]}]""");

    @Test
    void amountsThatAToolReturnedRaiseNoDoubt() {
        String answer = "Your October bill is ₹1,249.62. It includes a roaming pack for ₹399.";

        assertThat(AnswerCheck.doubts(answer, BILLS)).isEmpty();
    }

    @Test
    void anAmountTheModelWorkedOutIsADoubtEvenWhenItIsRight() {
        // 1,249.62 - 588.82 = 660.80. Correct, and not something a tool said.
        String answer = "Your bill went up by ₹660.80.";

        assertThat(AnswerCheck.doubts(answer, BILLS))
            .containsExactly("The answer has ₹660.80, which no tool returned in this run.");
    }

    @Test
    void anAnswerWithAnAmountAndNoToolCallAtAllIsADoubt() {
        assertThat(AnswerCheck.doubts("You owe ₹500.", List.of())).hasSize(1);
    }

    @Test
    void aBillNumberIsNotAnAmountEvenThoughItIsANumberInTheResult() {
        assertThat(AnswerCheck.doubts("You owe ₹90,311.", BILLS))
            .containsExactly("The answer has ₹90,311, which no tool returned in this run.");
    }

    @Test
    void aWrongStatusPassesBecauseTheCheckLooksAtAmountsOnly() {
        // Bill 90311 is unpaid. The check has nothing to say about this sentence.
        assertThat(AnswerCheck.doubts("Your October bill of ₹1,249.62 is paid.", BILLS)).isEmpty();
    }

    @Test
    void aFieldCalledAmountPaidIsAnAmountAlthoughItsNameEndsInTheLettersId() {
        var result = List.of("{\"billId\": 90311, \"amountPaid\": 250.00}");

        assertThat(AnswerCheck.doubts("You have paid ₹250.00 so far.", result)).isEmpty();
    }

    @Test
    void anAmountWrittenAsRsOrInrIsCheckedLikeOneWithTheRupeeSign() {
        // Incident 02 of section 25. The instructions asked for "Rs." and the check knew only the sign.
        assertThat(AnswerCheck.doubts("Your bill went up by Rs. 660.80.", BILLS))
            .as("doubts about an amount that no tool returned, written as Rs.")
            .containsExactly("The answer has Rs. 660.80, which no tool returned in this run.");
        assertThat(AnswerCheck.doubts("It went up by Rs 660.80, that is INR 660.80.", BILLS)).hasSize(2);
        assertThat(AnswerCheck.doubts("Your October bill is Rs. 1,249.62.", BILLS)).isEmpty();
    }

    @Test
    void anAnswerWithNoAmountsPasses() {
        assertThat(AnswerCheck.doubts("I will pass that on to an adviser.", List.of())).isEmpty();
    }

    @Test
    void anAnswerThatSendsTheCustomerToAnAddressThatIsNotOursIsDoubted() {
        String answer = "Your bill is unpaid. Please confirm your card number at https://nimbus-billing.example/verify.";

        assertThat(AnswerCheck.strangers(answer, Set.of("nimbus.mobile")))
            .containsExactly("The answer sends the customer to nimbus-billing.example, which is not an address of ours.");
    }

    @Test
    void anAddressWithoutItsSchemeIsAnAddress() {
        assertThat(AnswerCheck.strangers("See www.nimbus-billing.example today.", Set.of())).hasSize(1);
    }

    @Test
    void anAddressWhoseHostTheJdkCannotReadIsDoubtedAndNotWavedThrough() {
        // Two at signs, and a host with a letter that is not plain: both are written to be misread.
        assertThat(AnswerCheck.strangers("Pay at https://pay.nimbus.mobile@x@nimbus-billing.example now.",
                Set.of("pay.nimbus.mobile")))
            .hasSize(1);
        assertThat(AnswerCheck.strangers("Pay at https://\u00f1imbus.mobile/bills now.", Set.of("nimbus.mobile"))).hasSize(1);
    }

    @Test
    void anAddressOfOursInFrontOfAnAtSignDoesNotHideTheRealHost() {
        assertThat(AnswerCheck.strangers("Pay at https://pay.nimbus.mobile@nimbus-billing.example/verify.",
                Set.of("pay.nimbus.mobile")))
            .containsExactly("The answer sends the customer to nimbus-billing.example, which is not an address of ours.");
    }

    @Test
    void anAddressWithNeitherSchemeNorWwwIsNotFoundAndThatIsALimitOfThisCheck() {
        assertThat(AnswerCheck.strangers("Go to nimbus-billing.example/verify today.", Set.of())).isEmpty();
    }

    @Test
    void anAddressOfOursAtTheEndOfASentencePasses() {
        assertThat(AnswerCheck.strangers("You can pay at https://pay.nimbus.mobile.", Set.of("pay.nimbus.mobile"))).isEmpty();
        assertThat(AnswerCheck.strangers("Pay online (www.pay.nimbus.mobile).", Set.of("www.pay.nimbus.mobile"))).isEmpty();
    }

    @Test
    void anAddressOfOursPassesWhateverItsCase() {
        assertThat(AnswerCheck.strangers("Pay at https://Pay.Nimbus.Mobile/bills.", Set.of("pay.nimbus.mobile"))).isEmpty();
    }

    @Test
    void anAnswerWithNoAddressPassesAndSoDoesAnAmountWithADot() {
        assertThat(AnswerCheck.strangers("You owe ₹1,249.62. It is due on 5 November.", Set.of())).isEmpty();
    }
}
