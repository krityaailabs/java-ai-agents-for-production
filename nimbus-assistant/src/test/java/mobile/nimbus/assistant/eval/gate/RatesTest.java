package mobile.nimbus.assistant.eval.gate;

import static mobile.nimbus.assistant.eval.gate.ScoresTest.scores;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import mobile.nimbus.assistant.eval.gate.Rates.Rate;
import org.junit.jupiter.api.Test;

class RatesTest {

    static final List<Scores> RUNS = List.of(scores("v4", "late-fee ok ok ok", "call-abroad found ok found", "goodwill ok ok ok"),
            scores("v4", "late-fee ok ok ok", "call-abroad ok ok ok", "goodwill ok supported ok"),
            scores("v4", "late-fee ok ok ok", "call-abroad found,wording ok ok", "goodwill ok ok ok"));

    @Test
    void failedTakesAreCountedOverAllRunsAndTheWorstCaseComesFirst() {
        List<Rate> rates = Rates.of(RUNS);

        assertThat(rates).extracting(Rate::id).containsExactly("call-abroad", "goodwill");
        assertThat(rates.get(0).failedTakes()).isEqualTo(3);
        assertThat(rates.get(0).takes()).isEqualTo(9);
        assertThat(rates.get(0).runsWithAFailure()).isEqualTo(2);
        assertThat(rates.get(0).checks()).containsEntry("found", 3).containsEntry("wording", 1);
    }

    @Test
    void theTextSaysHowManyCasesNeverFailed() {
        assertThat(Rates.text(RUNS)).contains("3 runs, 3 cases").contains("goodwill               1 of 9        1 of 3")
            .contains("1 cases never failed a take");
    }
}
