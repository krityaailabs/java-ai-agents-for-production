package mobile.nimbus.assistant.loop;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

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
    void anAnswerWithNoAmountsPasses() {
        assertThat(AnswerCheck.doubts("I will pass that on to an adviser.", List.of())).isEmpty();
    }
}
