package mobile.nimbus.assistant.policy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class PromptFilesTest {

    private final PromptFiles prompts = new PromptFiles();

    @Test
    void theLinesOfAFileBecomeOneParagraph() {
        String text = this.prompts.text("policy-v1");

        assertThat(text).doesNotContain("\n")
            .startsWith("You are the assistant of Nimbus Mobile, a mobile network operator in India. {reader} Answer only from")
            .endsWith("Amounts are in Indian rupees. Reply in at most three sentences.");
    }

    @Test
    void aVersionThatDoesNotExistIsAnErrorThatNamesTheFile() {
        assertThatThrownBy(() -> this.prompts.text("policy-v99")).hasMessageContaining("prompts/policy-v99.txt");
    }

    @Test
    void aNameIsNeverAPath() {
        assertThatThrownBy(() -> this.prompts.text("../application")).isInstanceOf(IllegalArgumentException.class);
    }
}
