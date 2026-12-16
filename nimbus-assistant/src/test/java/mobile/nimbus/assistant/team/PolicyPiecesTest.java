package mobile.nimbus.assistant.team;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import mobile.nimbus.assistant.policy.PolicyAnswers;
import mobile.nimbus.assistant.release.ProviderSkipped;

/** The team's search while the provider is down (section 24): a search that was not made is not "nothing was found". */
class PolicyPiecesTest {

    @Test
    void aSearchThatWasNotMadeIsNotReportedAsNothingInOurDocuments() {
        PolicyAnswers answers = mock(PolicyAnswers.class);
        when(answers.pieces(any(), any())).thenThrow(new ProviderSkipped(Duration.ofSeconds(20)));
        var arguments = JsonMapper.builder().build().readTree("{\"question\": \"Can I pause my plan?\"}");

        for (boolean asData : new boolean[] { false, true }) {
            assertThatThrownBy(() -> new PolicyPieces(answers, asData).call(arguments, 1042)).isInstanceOf(ProviderSkipped.class);
        }
    }
}
