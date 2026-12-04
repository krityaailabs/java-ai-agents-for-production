package mobile.nimbus.network;

import java.util.List;
import java.util.Map;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/**
 * What the network team knows about a tower. The field names are theirs. The field note is
 * what the engineers type into their own system, in their own words: nobody checks its form.
 */
@RestController
public class TowerController {

    /**
     * @param plannedWork null when no work is planned on the tower
     * @param neighboursDown towers next to this one that are down as well
     */
    public record Tower(String towerId, String area, int linesServed, PlannedWork plannedWork, List<String> neighboursDown,
            String fieldNote) {
    }

    public record PlannedWork(String from, String until, String reason) {
    }

    static final Map<String, Tower> TOWERS = Map.of(
            "T-4117", new Tower("T-4117", "Harbour district", 40000, null, List.of(),
                    "Fibre cut by roadworks on Harbour Road. Splicing crew on site, they think three hours."),
            "T-2051", new Tower("T-2051", "Mill Road", 1200,
                    new PlannedWork("2026-11-12T09:00:00Z", "2026-11-12T11:00:00Z", "antenna replacement"), List.of(),
                    "Antenna swap as planned."),
            "T-3308", new Tower("T-3308", "Old Town", 6500, null, List.of("T-3309"),
                    "Mains power lost across Old Town. No estimate from the power company yet."),
            "T-3309", new Tower("T-3309", "Old Town east", 5200, null, List.of("T-3308"), "Same power cut as T-3308."));

    @GetMapping("/towers/{towerId}")
    public ResponseEntity<Tower> tower(@PathVariable String towerId) {
        Tower tower = TOWERS.get(towerId);
        return tower == null ? ResponseEntity.notFound().build() : ResponseEntity.ok(tower);
    }
}
