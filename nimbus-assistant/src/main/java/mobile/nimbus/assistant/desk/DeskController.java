package mobile.nimbus.assistant.desk;

import mobile.nimbus.assistant.desk.Desk.DeskAnswer;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** The adviser types a question in their own words. A router decides which fixed path answers it. */
@RestController
public class DeskController {

    public record Question(int customerId, String question) {
    }

    private final Desk desk;

    public DeskController(Desk desk) {
        this.desk = desk;
    }

    @PostMapping("/desk")
    public DeskAnswer desk(@RequestBody Question question) {
        return this.desk.answer(question.customerId(), question.question());
    }
}
