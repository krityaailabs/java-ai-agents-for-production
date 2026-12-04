package mobile.nimbus.outage;

import java.util.List;

import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Once a second: settle what has gone quiet, and tell the customers of what has settled. Every
 * step is a conditional update, so two workers that do this at the same time tell nobody twice.
 */
@Component
@EnableScheduling
@RestController
class Settling {

    private final Incidents incidents;

    Settling(Incidents incidents) {
        this.incidents = incidents;
    }

    @Scheduled(fixedDelayString = "${nimbus.outage.settle-every:1s}")
    void tick() {
        this.incidents.ids("OPEN").forEach(this.incidents::settle);
        for (long id : this.incidents.ids("SETTLED")) {
            var incident = this.incidents.incident(id);
            this.incidents.notify(id, LineEvents.DOWN_TEXT.formatted(incident.tower()));
        }
    }

    @GetMapping("/internal/incidents")
    List<Incidents.Incident> incidents() {
        return this.incidents.all();
    }
}
