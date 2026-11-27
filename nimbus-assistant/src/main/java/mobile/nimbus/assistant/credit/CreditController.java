package mobile.nimbus.assistant.credit;

import java.util.List;
import java.util.Optional;

import mobile.nimbus.assistant.credit.CreditAgent.Handled;
import mobile.nimbus.assistant.loop.AgentLoop.Run;
import mobile.nimbus.assistant.replay.ReplayServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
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

    /**
     * What the app shows.
     *
     * @param reference what to ask again with while a person decides; null when nothing is waiting
     * @param status WAITING while a person decides, otherwise ANSWERED
     */
    public record Answer(String reference, String status, String answer) {
    }

    static final String WAITING = "WAITING";

    static final String ANSWERED = "ANSWERED";

    private final CreditAgent agent;

    private final Credits credits;

    private final Optional<ReplayServer> replay;

    public CreditController(CreditAgent agent, Credits credits, Optional<ReplayServer> replay) {
        this.agent = agent;
        this.credits = credits;
        this.replay = replay;
    }

    @PostMapping("/credits")
    public Answer ask(@RequestBody Request request) {
        Handled handled = handle(request);
        return new Answer(handled.reference(), handled.reference() == null ? ANSWERED : WAITING, handled.run().answer());
    }

    /** What has become of a request that waits. Asked by the app, with the reference the customer was given. */
    @GetMapping("/credits/{reference}")
    public ResponseEntity<Answer> status(@PathVariable String reference, @RequestParam int customerId) {
        // A reference of another customer gets the same answer as a reference that does not exist.
        return this.credits.find(reference)
            .filter(one -> one.customerId() == customerId)
            .map(one -> ResponseEntity.ok(new Answer(one.reference(), WAITING, Credits.meanwhile(one))))
            .orElseGet(() -> ResponseEntity.notFound().build());
    }

    /** Everything that waits for a decision, oldest first. For the advisers' screen, not for the app. */
    @GetMapping("/internal/credits")
    public List<Credits.Waiting> waiting() {
        return this.credits.waiting();
    }

    /** The whole record of the run, for the people who operate the service. Not for the app. */
    @PostMapping("/internal/credits/runs")
    public Run explain(@RequestBody Request request, @RequestParam(defaultValue = "1") int take) {
        // With recordings, ?take=2 is the model's second answer to the same request.
        return this.replay.map(server -> server.withTake(take, false, () -> handle(request).run()))
            .orElseGet(() -> handle(request).run());
    }

    private Handled handle(Request request) {
        return this.agent.handle(request.customerId(), request.request(), event -> log.debug("EVENT {}", event));
    }

}
