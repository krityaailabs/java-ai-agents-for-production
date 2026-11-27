package mobile.nimbus.assistant.credit;

import java.util.Optional;

import mobile.nimbus.assistant.loop.AgentLoop.Run;
import mobile.nimbus.assistant.replay.ReplayServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Requests for a credit, from customers in the self-service app. As everywhere in this course, the
 * customer's number is a field of the request: there is no login of a customer yet.
 */
@RestController
public class CreditController {

    private static final Logger log = LoggerFactory.getLogger(CreditController.class);

    public record Request(int customerId, String request) {
    }

    /** What the app shows. */
    public record Answer(String answer) {
    }

    private final CreditAgent agent;

    private final Optional<ReplayServer> replay;

    public CreditController(CreditAgent agent, Optional<ReplayServer> replay) {
        this.agent = agent;
        this.replay = replay;
    }

    @PostMapping("/credits")
    public Answer ask(@RequestBody Request request) {
        return new Answer(run(request).answer());
    }

    /** The whole record of the run, for the people who operate the service. Not for the app. */
    @PostMapping("/internal/credits/runs")
    public Run explain(@RequestBody Request request, @RequestParam(defaultValue = "1") int take) {
        // With recordings, ?take=2 is the model's second answer to the same request.
        return this.replay.map(server -> server.withTake(take, false, () -> run(request))).orElseGet(() -> run(request));
    }

    private Run run(Request request) {
        return this.agent.handle(request.customerId(), request.request(), event -> log.debug("EVENT {}", event));
    }

}
