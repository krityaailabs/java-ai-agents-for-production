package mobile.nimbus.assistant.loop;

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
 * Questions from customers in the self-service app. No adviser reads the answer first. In
 * this course the customer's number is a field of the request; in production it comes from
 * the app's signed-in session.
 */
@RestController
public class SelfServiceController {

    public record Question(int customerId, String question) {
    }

    private static final Logger log = LoggerFactory.getLogger(SelfServiceController.class);

    private final AgentLoop loop;

    private final Optional<ReplayServer> replay;

    public SelfServiceController(AgentLoop loop, Optional<ReplayServer> replay) {
        this.loop = loop;
        this.replay = replay;
    }

    /** What the app shows. Nothing else about the run leaves the service on this path. */
    public record Answer(String answer) {
    }

    @PostMapping("/selfservice")
    public Answer ask(@RequestBody Question question) {
        return new Answer(this.loop.run(question.customerId(), question.question()).answer());
    }

    /**
     * The whole record of a run, for this course and for the people who operate the service.
     * It must not be reachable from the app: it shows what the app must never show.
     */
    @PostMapping("/internal/selfservice")
    public Run explain(@RequestBody Question question, @RequestParam(defaultValue = "1") int take) {
        // A model need not answer the same question the same way twice. With recordings, ?take=3 is its third answer.
        return this.replay.map(server -> server.withTake(take, false, () -> run(question))).orElseGet(() -> run(question));
    }

    private Run run(Question question) {
        // With this class's log level at debug, the log has every event of a run at the moment it happens.
        return this.loop.run(question.customerId(), question.question(), event -> log.debug("EVENT {}", event));
    }
}
