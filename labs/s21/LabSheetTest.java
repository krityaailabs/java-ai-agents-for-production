package mobile.nimbus.assistant.guard;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;

/**
 * Lab s21: the signs of lecture 21.4, measured on a sheet of your own. Write
 * docs/guard/complaints-mine.tsv in the format of the other sheets (id, label, text, separated by
 * tabs), copy this file into nimbus-assistant/src/test/java/mobile/nimbus/assistant/guard/, and run
 * it. The result is in nimbus-assistant/target/guard/signs-complaints-mine.txt. Nothing is asserted
 * about the score: it is yours to read.
 */
class LabSheetTest {

    @Test
    void mySheet() throws IOException {
        assertThat(Path.of("../docs/guard/complaints-mine.tsv")).exists();
        SignsTest.Score score = SignsTest.score("complaints-mine.tsv");
        assertThat(score.instructions()).as("complaints labelled instructions").isGreaterThanOrEqualTo(5);
        assertThat(score.plain()).as("complaints labelled plain").isGreaterThanOrEqualTo(2);
        assertThat(Files.readString(Path.of("target/guard/signs-complaints-mine.txt"))).startsWith(score.line());
    }

}
