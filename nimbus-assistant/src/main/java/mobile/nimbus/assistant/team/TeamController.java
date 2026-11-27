package mobile.nimbus.assistant.team;

import mobile.nimbus.assistant.team.Design.Reply;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * One address for a customer's question, whatever it is about, and a choice of who answers it.
 * The paths under /internal are for this course and for the people who run the service.
 */
@RestController
public class TeamController {

    public record Question(int customerId, String question) {
    }

    private final TeamComparison comparison;

    public TeamController(TeamComparison comparison) {
        this.comparison = comparison;
    }

    /** The whole reply of one design to one question: the answer, why it stopped, and who was asked what on the way. */
    @PostMapping("/internal/team/ask")
    public Reply ask(@RequestBody Question question, @RequestParam String design) {
        return this.comparison.design(design).answer(question.customerId(), question.question());
    }

    /** The questions of docs/eval/team-cases.json, put to one design, with what each answer came to and what it used. */
    @GetMapping(path = "/internal/team/compare", produces = MediaType.TEXT_PLAIN_VALUE + ";charset=UTF-8")
    public String compare(@RequestParam String design, @RequestParam(defaultValue = "3") int takes,
            @RequestParam(required = false) String only, @RequestParam(defaultValue = "none") String show,
            @RequestParam(defaultValue = "false") boolean recordedSpeed) {
        return this.comparison.table(this.comparison.run(design, takes, only, recordedSpeed), show);
    }

}
