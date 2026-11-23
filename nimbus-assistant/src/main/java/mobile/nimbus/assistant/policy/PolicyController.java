package mobile.nimbus.assistant.policy;


import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Questions about the company's policies. */
@RestController
public class PolicyController {

    private final PolicyAnswers answers;

    public PolicyController(PolicyAnswers answers) {
        this.answers = answers;
    }

    public record Question(String question) {
    }

    /** The longest question that is passed on. Every character of a question is paid for. */
    static final int LONGEST = 500;

    /** A question that is missing, empty or too long is refused before anything is searched or sent to a model. */
    static String checked(Question question) {
        if (question == null || question.question() == null || question.question().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "a question is needed");
        }
        if (question.question().length() > LONGEST) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "a question may have at most " + LONGEST + " characters");
        }
        return question.question();
    }

    /** The customer channel: a question about plans, fees and rules. */
    @PostMapping("/policy/ask")
    public PolicyAnswers.Answer ask(@RequestBody Question question) {
        return this.answers.answer(checked(question));
    }
}
