package mobile.nimbus.assistant.loop;

import mobile.nimbus.assistant.loop.AgentLoop.Run;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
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

    private final AgentLoop loop;

    public SelfServiceController(AgentLoop loop) {
        this.loop = loop;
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
    public Run explain(@RequestBody Question question) {
        return this.loop.run(question.customerId(), question.question());
    }
}
