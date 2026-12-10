package mobile.nimbus.assistant.policy;

import static org.assertj.core.api.Assertions.assertThat;

import mobile.nimbus.assistant.meter.Routes;
import org.junit.jupiter.api.Test;

/**
 * What goes into the key of the answer cache besides the question and the pieces. Each of these
 * changes what the model is asked, so each must change the key: an answer made with other
 * instructions, by another model or on another route is never served as this one.
 */
class HowAskedTest {

    static final String INSTRUCTIONS = "Answer only from the extracts.";

    static final Routes.Route LOW = new Routes.Route("low", "", null);

    static final String AS_SHIPPED = PolicyAnswers.howAsked(INSTRUCTIONS, "gpt-6-luna", null, false, true);

    @Test
    void otherInstructionsAreAskedAnotherWay() {
        assertThat(PolicyAnswers.howAsked(INSTRUCTIONS + " Name the source.", "gpt-6-luna", null, false, true)).isNotEqualTo(AS_SHIPPED);
    }

    @Test
    void anotherModelIsAskedAnotherWay() {
        assertThat(PolicyAnswers.howAsked(INSTRUCTIONS, "gpt-6.1-terra", null, false, true)).isNotEqualTo(AS_SHIPPED);
    }

    @Test
    void aRouteAndEachOfItsSettingsIsAskedAnotherWay() {
        String low = PolicyAnswers.howAsked(INSTRUCTIONS, "gpt-6-luna", LOW, false, true);
        assertThat(low).isNotEqualTo(AS_SHIPPED);
        assertThat(PolicyAnswers.howAsked(INSTRUCTIONS, "gpt-6-luna", new Routes.Route("none", "", null), false, true)).isNotEqualTo(low);
        assertThat(PolicyAnswers.howAsked(INSTRUCTIONS, "gpt-6-luna", new Routes.Route("low", "flex", null), false, true)).isNotEqualTo(low);
    }

    @Test
    void eachSwitchOfTheAnswersIsAskedAnotherWay() {
        assertThat(PolicyAnswers.howAsked(INSTRUCTIONS, "gpt-6-luna", null, true, true)).isNotEqualTo(AS_SHIPPED);
        assertThat(PolicyAnswers.howAsked(INSTRUCTIONS, "gpt-6-luna", null, false, false)).isNotEqualTo(AS_SHIPPED);
    }

    @Test
    void theSameWayOfAskingIsTheSameText() {
        assertThat(PolicyAnswers.howAsked(INSTRUCTIONS, "gpt-6-luna", null, false, true)).isEqualTo(AS_SHIPPED);
    }
}
