package mobile.nimbus.assistant.letters;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * A slow model: replay answers a triage after 1.5 seconds, as slowly as it was recorded, and one
 * attempt may take 0.5 seconds. The triage gives up on its own, long before any caller of the
 * section stops waiting: two attempts, because the provider client tries a timed-out call once more,
 * and its short wait between them. Measured here: 0.5 to 1.5 seconds.
 */
@SpringBootTest(properties = { "nimbus.replay.port=18201", "nimbus.replay.recorded-speed=true",
        "nimbus.replay.max-delay-ms=1500", "nimbus.letters.triage-timeout=500ms" })
class TriageTimeoutReplayTest {

    @Autowired
    LetterTriage triage;

    @Test
    void aSlowModelEndsTheTriageInsteadOfTheCaller() throws IOException {
        String letter = Files.readString(Path.of("..", "nimbus-integration", "samples", "letters", "L-04.txt"), StandardCharsets.UTF_8);
        long started = System.nanoTime();

        // The client reports the limit as a timeout, or as a call that was cancelled: either way the triage ends.
        assertThatThrownBy(() -> this.triage.triage("L-04", letter)).isInstanceOf(RuntimeException.class);

        long elapsedMs = (System.nanoTime() - started) / 1_000_000;
        // At most two attempts of half a second and the wait between them; nowhere near the 30 s of a caller.
        assertThat(elapsedMs).isBetween(450L, 3_000L);
    }
}
