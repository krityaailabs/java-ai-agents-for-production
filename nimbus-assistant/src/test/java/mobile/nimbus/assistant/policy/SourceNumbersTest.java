package mobile.nimbus.assistant.policy;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class SourceNumbersTest {

    @Test
    void theNumbersOfSourcesAreTakenOutOfAnAnswerWhereverTheyStand() {
        assertThat(PolicyAnswers.withoutSourceNumbers("The fee is ₹100. [1]")).isEqualTo("The fee is ₹100.");
        assertThat(PolicyAnswers.withoutSourceNumbers("It starts abroad. Its validity runs from activation. [2][4]"))
            .isEqualTo("It starts abroad. Its validity runs from activation.");
        assertThat(PolicyAnswers.withoutSourceNumbers("The charge appears on the bill for that month [1]."))
            .isEqualTo("The charge appears on the bill for that month.");
    }

    @Test
    void anAnswerWithoutThemIsLeftAsItIs() {
        assertThat(PolicyAnswers.withoutSourceNumbers("ROAM-7 costs ₹399.")).isEqualTo("ROAM-7 costs ₹399.");
    }
}
