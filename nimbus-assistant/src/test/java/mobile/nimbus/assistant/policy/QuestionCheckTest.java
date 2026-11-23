package mobile.nimbus.assistant.policy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import mobile.nimbus.assistant.policy.PolicyController.Question;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

class QuestionCheckTest {

    @Test
    void aQuestionIsPassedOnAsItIs() {
        assertThat(PolicyController.checked(new Question("How much is the late payment fee?")))
            .isEqualTo("How much is the late payment fee?");
    }

    @Test
    void nothingAndTooMuchAreRefusedBeforeAnythingIsSearched() {
        assertThatThrownBy(() -> PolicyController.checked(null)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> PolicyController.checked(new Question(null))).hasMessageContaining("a question is needed");
        assertThatThrownBy(() -> PolicyController.checked(new Question("   "))).hasMessageContaining("a question is needed");
        assertThatThrownBy(() -> PolicyController.checked(new Question("x".repeat(501)))).hasMessageContaining("at most 500");
    }
}
