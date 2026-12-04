package mobile.nimbus.outage;

import java.util.List;
import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** For the people who run the worker. None of this is reachable by a customer or by the feed. */
@RestController
class DeadLetterController {

    private final DeadLetters dead;

    DeadLetterController(DeadLetters dead) {
        this.dead = dead;
    }

    @PostMapping("/internal/dead-letters/drain")
    Map<String, Integer> drain() {
        return Map.of("moved", this.dead.drain());
    }

    @GetMapping("/internal/dead-letters")
    List<DeadLetters.Group> summary() {
        return this.dead.summary();
    }

    @PostMapping("/internal/dead-letters/replay")
    Map<String, Integer> replay(@RequestParam String reason) {
        return Map.of("sentBack", this.dead.replay(reason));
    }
}
