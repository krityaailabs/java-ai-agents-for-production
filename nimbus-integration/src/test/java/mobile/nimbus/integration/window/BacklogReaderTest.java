package mobile.nimbus.integration.window;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import mobile.nimbus.integration.window.BacklogReader.Letter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.batch.infrastructure.item.ExecutionContext;

/** Where a window that stopped goes on: after the last file it read, by path, never on a file it read before. */
class BacklogReaderTest {

    @TempDir
    Path export;

    void letter(String day, String id) throws Exception {
        Files.createDirectories(this.export.resolve(day));
        Files.writeString(this.export.resolve(day).resolve(id + ".txt"), "Letter " + id);
    }

    static List<String> readAll(BacklogReader reader) throws Exception {
        List<String> ids = new ArrayList<>();
        for (Letter letter = reader.read(); letter != null; letter = reader.read()) {
            ids.add(letter.letterId());
        }
        return ids;
    }

    @Test
    void aSecondWindowGoesOnAfterTheLastFileThatWasCommitted() throws Exception {
        letter("2026-11-28", "L-01");
        letter("2026-11-28", "L-02");
        letter("2026-11-29", "L-03");
        ExecutionContext saved = new ExecutionContext();
        BacklogReader first = new BacklogReader(this.export);
        first.open(saved);
        assertThat(first.read().letterId()).isEqualTo("L-01");
        assertThat(first.read().letterId()).isEqualTo("L-02");
        first.update(saved);

        BacklogReader second = new BacklogReader(this.export);
        second.open(saved);

        assertThat(readAll(second)).containsExactly("L-03");
    }

    @Test
    void aDayExportedLateBeforeThePositionIsNotReadAndNothingIsReadTwice() throws Exception {
        letter("2026-11-28", "L-01");
        letter("2026-11-28", "L-02");
        letter("2026-11-29", "L-04");
        ExecutionContext saved = new ExecutionContext();
        BacklogReader first = new BacklogReader(this.export);
        first.open(saved);
        first.read();
        first.read();
        first.update(saved);
        // An older day, exported after the first window: it sorts before where that window stopped.
        letter("2026-11-27", "L-00");

        BacklogReader second = new BacklogReader(this.export);
        second.open(saved);

        // A count of two files read would now land on L-02 and read it again. The path does not.
        assertThat(readAll(second)).containsExactly("L-04");
    }
}
