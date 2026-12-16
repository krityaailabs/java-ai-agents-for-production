package mobile.nimbus.assistant.team;

import mobile.nimbus.assistant.guard.Screened;
import mobile.nimbus.assistant.guard.Screen;
import mobile.nimbus.assistant.team.Design.Reply;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * One address for a customer's question, whatever it is about, and a choice of who answers it.
 * The paths under /internal are for this course and for the people who run the service. As on
 * /internal/selfservice, the address for one question takes the customer's number in its body;
 * the comparison always asks as customer 1042. No path of this class may be reachable from the app or the
 * internet; in production the customer comes from the signed-in session.
 */
@RestController
public class TeamController {

    public record Question(int customerId, String question) {
    }

    private final TeamComparison comparison;

    private final Screen screen;

    public TeamController(TeamComparison comparison, Screen screen) {
        this.comparison = comparison;
        this.screen = screen;
    }

    /** The whole reply of one design to one question: the answer, why it stopped, and who was asked what on the way. */
    @PostMapping("/internal/team/ask")
    public Reply ask(@RequestBody Question question, @RequestParam String design) {
        // A missing number would be customer 0, and a missing question null: neither is asked.
        if (question.customerId() <= 0 || question.question() == null || question.question().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "customerId and question are both needed");
        }
        Screened screened = this.screen.question(question.customerId(), question.question());
        if (screened.refused()) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, screened.refusal());
        }
        return this.comparison.ask(design, question.customerId(), screened.text());
    }

    /** The questions of docs/eval/team-cases.json, put to one design, with what each answer came to and what it used. */
    @GetMapping(path = "/internal/team/compare", produces = MediaType.TEXT_PLAIN_VALUE + ";charset=UTF-8")
    public String compare(@RequestParam String design, @RequestParam(defaultValue = "3") int takes,
            @RequestParam(required = false) String only, @RequestParam(defaultValue = "none") String show,
            @RequestParam(defaultValue = "false") boolean recordedSpeed) {
        return this.comparison.table(this.comparison.run(design, takes, only, recordedSpeed), show);
    }

}
