package mobile.nimbus.assistant.eval.gate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ScoresTest {

    static Scores scores(String prompt, String... lines) {
        Map<String, List<String>> cases = new LinkedHashMap<>();
        for (String line : lines) {
            String[] parts = line.split(" ");
            cases.put(parts[0], List.of(parts).subList(1, parts.length));
        }
        return new Scores(prompt, "v3", 3, cases);
    }

    @Test
    void aFileThatWasWrittenReadsBackAsTheSameScores(@TempDir Path folder) {
        Scores scores = scores("v4", "late-fee ok ok ok", "call-abroad found ok found,wording");

        scores.write(folder.resolve("deep/scores.tsv"));

        assertThat(Scores.read(folder.resolve("deep/scores.tsv"))).isEqualTo(scores);
    }

    @Test
    void aCasePassesOnlyIfEveryTakePassed() {
        Scores scores = scores("v4", "late-fee ok ok ok", "call-abroad found ok found,wording");

        assertThat(scores.passed("late-fee")).isTrue();
        assertThat(scores.passed("call-abroad")).isFalse();
        assertThat(scores.passes("call-abroad")).isEqualTo(1);
        assertThat(scores.failed("call-abroad", "wording")).isTrue();
        assertThat(scores.failed("call-abroad", "never")).isFalse();
    }

    @Test
    void aFileFromWindowsWithItsLineEndingsIsReadTheSame() {
        String text = scores("v4", "late-fee ok ok ok").text();

        assertThat(Scores.parse(text.replace("\n", "\r\n"))).isEqualTo(Scores.parse(text));
    }

    @Test
    void linesThatAreCommentsAreNotCases() {
        String text = scores("v4", "late-fee ok ok ok").text() + "# late-fee take 1, facts: no \"₹100\"\n";

        assertThat(Scores.parse(text).cases()).containsOnlyKeys("late-fee");
    }

    @Test
    void aFileWithoutItsFirstLineOrWithATakeMissingIsRefused() {
        assertThatThrownBy(() -> Scores.parse("late-fee\tok\tok\tok\n")).hasMessageContaining("first line");
        assertThatThrownBy(() -> Scores.parse("# instructions v4, judge v3, 3 takes\nlate-fee\tok\tok\n"))
            .hasMessageContaining("late-fee");
        assertThatThrownBy(() -> Scores.parse("# instructions v4, judge v3, 1 take\nlate-fee\tok\nlate-fee\tok\n"))
            .hasMessageContaining("late-fee");
    }
}
