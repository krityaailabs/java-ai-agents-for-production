package mobile.nimbus.assistant.experiments;

import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Run an experiment with curl, for example: curl -s localhost:8080/experiments/repeat */
@RestController
@RequestMapping(path = "/experiments", produces = MediaType.TEXT_PLAIN_VALUE + ";charset=UTF-8")
public class ExperimentsController {

    private final Experiments experiments;

    public ExperimentsController(Experiments experiments) {
        this.experiments = experiments;
    }

    @GetMapping("/repeat")
    public String repeat(@RequestParam(defaultValue = "5") int times) {
        return this.experiments.repeat(times);
    }

    @GetMapping("/shape")
    public String shape(@RequestParam(defaultValue = "5") int times) {
        return this.experiments.shape(times);
    }

    @GetMapping("/tokens")
    public String tokens() {
        return this.experiments.tokens();
    }

    @GetMapping("/effort")
    public String effort() {
        return this.experiments.effort();
    }

    @GetMapping("/limit")
    public String limit(@RequestParam(defaultValue = "40") int max) {
        return this.experiments.limit(max);
    }

    @GetMapping("/temperature")
    public String temperature(@RequestParam(defaultValue = "0") double value) {
        return this.experiments.temperature(value);
    }

    @GetMapping("/context")
    public String context() {
        return this.experiments.context();
    }

    @GetMapping("/cost")
    public String cost(@RequestParam(defaultValue = "40000") long perDay) {
        return this.experiments.cost(perDay);
    }

    @GetMapping("/latency")
    public String latency(@RequestParam(defaultValue = "5") int times,
            @RequestParam(defaultValue = "0") long timeoutMs) {
        return this.experiments.latency(times, timeoutMs);
    }
}
