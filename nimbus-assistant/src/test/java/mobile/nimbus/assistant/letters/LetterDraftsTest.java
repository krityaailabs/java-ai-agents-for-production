package mobile.nimbus.assistant.letters;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;

import mobile.nimbus.assistant.letters.LetterController.DraftRequest;
import mobile.nimbus.assistant.letters.LetterRuns.Claim;
import mobile.nimbus.assistant.loop.AgentLoop;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;

/** The service around the claim: a run that fails gives the letter back, and a request that finds it busy gets 409. */
class LetterDraftsTest {

    static final mobile.nimbus.assistant.guard.Screen SCREEN = new mobile.nimbus.assistant.guard.Screen(500, 2000);

    final JdbcClient jdbc = JdbcClient.create(LetterRunsTest.fresh());

    final AgentLoop loop = mock(AgentLoop.class);

    final LetterDrafts drafts = new LetterDrafts(this.loop, this.jdbc, true, Duration.ofMinutes(2), Duration.ofMillis(600));

    @Test
    void aRunThatFailsGivesTheLetterBackForTheNextRequest() {
        when(this.loop.run(anyInt(), anyString())).thenThrow(new IllegalStateException("the provider did not answer"));

        assertThatThrownBy(() -> this.drafts.draft("L-07", 1105, "Is my bill paid?")).hasMessageContaining("did not answer");

        assertThat(new LetterRuns(this.jdbc, Duration.ofMinutes(2), Clock.systemUTC()).claim("L-07", "same")).isInstanceOf(Claim.Mine.class);
    }

    @Test
    void aRequestForALetterThatIsBeingDraftedGets409AndRunsNothing() {
        String same = LetterDrafts.fingerprint(1105, "Is my bill paid?");
        assertThat(new LetterRuns(this.jdbc, Duration.ofMinutes(2), Clock.systemUTC()).claim("L-08", same)).isInstanceOf(Claim.Mine.class);

        var answer = new LetterController(null, this.drafts, SCREEN).draft(new DraftRequest("L-08", 1105, "Is my bill paid?"));

        assertThat(answer.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(answer.getHeaders().getFirst("Retry-After")).isEqualTo("5");
        verify(this.loop, never()).run(anyInt(), anyString());
    }

    @Test
    void theSameLetterNameForAnotherQuestionGets422AndRunsNothing() {
        String first = LetterDrafts.fingerprint(1105, "Is my bill paid?");
        assertThat(new LetterRuns(this.jdbc, Duration.ofMinutes(2), Clock.systemUTC()).claim("L-09", first)).isInstanceOf(Claim.Mine.class);

        var answer = new LetterController(null, this.drafts, SCREEN).draft(new DraftRequest("L-09", 1105, "Why is my bill so high?"));

        assertThat(answer.getStatusCode().value()).isEqualTo(422);
        verify(this.loop, never()).run(anyInt(), anyString());
    }

    @Test
    void aLetterIsScreenedBeforeItIsReadByAModel() {
        var triage = org.mockito.Mockito.mock(LetterTriage.class);
        var controller = new LetterController(triage, this.drafts, SCREEN);

        controller.triage(new LetterController.Letter("L-77", "My card 4111 1111 1111 1111 was charged twice."));

        org.mockito.Mockito.verify(triage).triage("L-77", "My card [card number] was charged twice.");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> controller.triage(new LetterController.Letter("L-78", "a".repeat(2001))))
            .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
    }
}
