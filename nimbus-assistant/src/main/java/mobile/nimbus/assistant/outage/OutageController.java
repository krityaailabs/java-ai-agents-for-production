package mobile.nimbus.assistant.outage;

import java.time.Instant;
import java.util.Optional;

import mobile.nimbus.assistant.replay.ReplayServer;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** For the outage worker, which calls it once for each incident. Not for customers. */
@RestController
public class OutageController {

    public record Incident(String tower, int lines, Instant from, Instant to) {
    }

    private final OutageAgent agent;

    private final Optional<ReplayServer> replay;

    public OutageController(OutageAgent agent, Optional<ReplayServer> replay) {
        this.agent = agent;
        this.replay = replay;
    }

    /**
     * @param take with recordings, which of the model's recorded answers to the same incident; the worker never sets it
     */
    @PostMapping("/internal/outage/assess")
    public Assessment assess(@RequestBody Incident incident, @RequestParam(defaultValue = "1") int take) {
        return this.replay.map(server -> server.withTake(take, false, () -> assess(incident))).orElseGet(() -> assess(incident));
    }

    private Assessment assess(Incident incident) {
        return this.agent.assess(incident.tower(), incident.lines(), incident.from(), incident.to());
    }
}
