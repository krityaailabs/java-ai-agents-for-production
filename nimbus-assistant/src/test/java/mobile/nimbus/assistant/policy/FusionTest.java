package mobile.nimbus.assistant.policy;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import mobile.nimbus.assistant.policy.PolicyIndex.Hit;
import org.junit.jupiter.api.Test;

class FusionTest {

    private static Hit piece(String id, double score) {
        return new Hit(id, score, "document", id, "Title", "1", "PUBLIC", "text of " + id);
    }

    @Test
    void aPieceThatBothSearchesFoundBeatsAPieceThatOneSearchPutFirst() {
        var byMeaning = List.of(piece("a", 0.9), piece("b", 0.8), piece("c", 0.7));
        var byWords = List.of(piece("d", 0.6), piece("b", 0.5));

        List<Hit> merged = Fusion.reciprocalRank(List.of(byMeaning, byWords), 4, 60);

        // b is second in both lists: 1/62 + 1/62. a and d are first in one list each: 1/61.
        assertThat(merged).extracting(Hit::id).containsExactly("b", "a", "d", "c");
        assertThat(merged.get(0).score()).isEqualTo(2.0 / 62);
    }

    @Test
    void theScoresOfTheSearchesPlayNoPartOnlyThePlaces() {
        var byMeaning = List.of(piece("a", 0.99), piece("b", 0.01));
        var byWords = List.of(piece("b", 0.02), piece("a", 0.01));

        List<Hit> merged = Fusion.reciprocalRank(List.of(byMeaning, byWords), 2, 60);

        // Each is first once and second once. The sums are equal, and the first list decides.
        assertThat(merged).extracting(Hit::id).containsExactly("a", "b");
        assertThat(merged.get(0).score()).isEqualTo(merged.get(1).score());
    }

    @Test
    void aPieceThatIsTooFarDownOneListGetsNothingFromIt() {
        // The lists are cut before they are merged. What the cut removes cannot add its points.
        var byMeaningCut = List.of(piece("a", 0.9), piece("b", 0.8));
        var byWords = List.of(piece("x", 0.6), piece("a", 0.5), piece("b", 0.5));

        assertThat(Fusion.reciprocalRank(List.of(byMeaningCut, byWords), 2, 60)).extracting(Hit::id)
            .containsExactly("a", "b");
    }

    @Test
    void theConstantDecidesWhetherOneFirstPlaceBeatsTwoMiddlingOnes() {
        // "code" is first by words and twelfth by meaning. "both" is fifth in each list.
        var byMeaning = new java.util.ArrayList<Hit>();
        var byWords = new java.util.ArrayList<Hit>();
        byWords.add(piece("code", 0.6));
        for (int i = 1; i <= 11; i++) {
            byMeaning.add(piece(i == 5 ? "both" : "m" + i, 1.0 - i / 100.0));
            if (i <= 4) {
                byWords.add(piece(i == 4 ? "both" : "w" + i, 0.5));
            }
        }
        byMeaning.add(piece("code", 0.5));

        // 60: 1/61 + 1/72 is less than 1/65 + 1/65. Agreement wins.
        assertThat(place("code", Fusion.reciprocalRank(List.of(byMeaning, byWords), 20, 60)))
            .isGreaterThan(place("both", Fusion.reciprocalRank(List.of(byMeaning, byWords), 20, 60)));
        // 10: 1/11 + 1/22 is more than 1/15 + 1/15. The first place wins.
        assertThat(place("code", Fusion.reciprocalRank(List.of(byMeaning, byWords), 20, 10)))
            .isLessThan(place("both", Fusion.reciprocalRank(List.of(byMeaning, byWords), 20, 10)));
    }

    private static int place(String id, List<Hit> merged) {
        return merged.stream().map(Hit::id).toList().indexOf(id) + 1;
    }

    @Test
    void noMoreThanWasAskedForAndNothingFromNothing() {
        assertThat(Fusion.reciprocalRank(List.of(List.of(piece("a", 1), piece("b", 1)), List.of()), 1, 60)).hasSize(1);
        assertThat(Fusion.reciprocalRank(List.of(List.of(), List.of()), 4, 60)).isEmpty();
    }
}
