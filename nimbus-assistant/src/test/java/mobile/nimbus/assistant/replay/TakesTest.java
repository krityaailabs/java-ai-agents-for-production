package mobile.nimbus.assistant.replay;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import mobile.nimbus.assistant.replay.ReplayServer.Recording;
import org.junit.jupiter.api.Test;

/**
 * Which recording answers which take. Record mode and replay mode must choose the same one, or a
 * conversation that was recorded one way is replayed another way, and its next request has no
 * recording. Found in section 16, where the takes of one question went different ways.
 */
class TakesTest {

    static Recording made(String file, int take) {
        return new Recording(file, null, 200, null, 0, null, take);
    }

    @Test
    void aRecordingThatSaysItsTakeAnswersThatTakeAndNoOther() {
        // The conversation of take 2 went another way, so this request was asked in takes 1 and 3 only.
        List<Recording> takes = List.of(made("s16-0001", 1), made("s16-0040", 3));

        assertThat(ReplayServer.chosen(takes, 1, false).file()).isEqualTo("s16-0001");
        assertThat(ReplayServer.chosen(takes, 3, false).file()).isEqualTo("s16-0040");
        assertThat(ReplayServer.chosen(takes, 3, true).file()).isEqualTo("s16-0040");
        assertThat(ReplayServer.chosen(takes, 2, false)).isNull();
        assertThat(ReplayServer.chosen(takes, 2, true)).isNull();
    }

    @Test
    void recordingsWithoutATakeAreChosenAsTheyAlwaysWere() {
        List<Recording> takes = List.of(made("s09-0001", 0), made("s09-0002", 0));

        // Replay: by position, and round again after the last one.
        assertThat(ReplayServer.chosen(takes, 1, false).file()).isEqualTo("s09-0001");
        assertThat(ReplayServer.chosen(takes, 2, false).file()).isEqualTo("s09-0002");
        assertThat(ReplayServer.chosen(takes, 3, false).file()).isEqualTo("s09-0001");
        // Record: a take beyond the last one has no recording yet, so it is recorded.
        assertThat(ReplayServer.chosen(takes, 2, true).file()).isEqualTo("s09-0002");
        assertThat(ReplayServer.chosen(takes, 3, true)).isNull();
    }

    @Test
    void aTakeRecordedLaterBesideOlderRecordingsIsFoundByItsNumber() {
        List<Recording> takes = List.of(made("s14-0001", 0), made("s16-0009", 3));

        assertThat(ReplayServer.chosen(takes, 1, false).file()).isEqualTo("s14-0001");
        assertThat(ReplayServer.chosen(takes, 3, false).file()).isEqualTo("s16-0009");
        assertThat(ReplayServer.chosen(takes, 2, false)).isNull();
    }

}
