package mobile.nimbus.assistant.policy;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import mobile.nimbus.assistant.policy.PolicyIndex.Hit;

/** Merges the lists of two or more searches into one. */
final class Fusion {

    private Fusion() {
    }

    /**
     * Reciprocal rank fusion. The scores of the searches are not used at all, only the places:
     * a similarity of 0.6 and a word rank of 0.6 mean different things, and places can be
     * compared. A piece gets 1 / (constant + place) from each list it is in, and the sums decide.
     *
     * @param constant decides how much being first is worth compared with being fifth. With the
     * usual 60, first place gives 1/61 and fifth place 1/65: nearly the same, so a piece that is
     * fairly good in both lists beats a piece that is first in one. With 10 it is 1/11 against
     * 1/15, and the top of a list counts for much more
     * @return the best pieces, best first, each with its sum as the score
     */
    static List<Hit> reciprocalRank(List<List<Hit>> lists, int howMany, int constant) {
        Map<String, Hit> pieces = new LinkedHashMap<>();
        Map<String, Double> sums = new LinkedHashMap<>();
        for (List<Hit> list : lists) {
            for (int place = 1; place <= list.size(); place++) {
                Hit hit = list.get(place - 1);
                pieces.putIfAbsent(hit.id(), hit);
                sums.merge(hit.id(), 1.0 / (constant + place), Double::sum);
            }
        }
        var merged = new ArrayList<Hit>();
        sums.forEach((id, sum) -> merged.add(pieces.get(id).withScore(sum)));
        // The sort keeps the order of pieces with equal sums: the first list wins a tie.
        merged.sort(Comparator.comparingDouble(Hit::score).reversed());
        return List.copyOf(merged.subList(0, Math.min(howMany, merged.size())));
    }
}
