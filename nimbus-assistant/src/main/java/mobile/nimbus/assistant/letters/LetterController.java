package mobile.nimbus.assistant.letters;

import org.springframework.web.server.ResponseStatusException;
import mobile.nimbus.assistant.guard.Screened;
import mobile.nimbus.assistant.guard.Screen;
import mobile.nimbus.assistant.letters.LetterDrafts.Outcome;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * The agent's side of the operations team's routes. The routes own the letters, the folders and
 * the queues; this service owns the model, its instructions, its checks and its recordings.
 */
@RestController
public class LetterController {

    public record Letter(String letterId, String text) {
    }

    public record DraftRequest(String letterId, int customerId, String question) {
    }

    private final LetterTriage triage;

    private final LetterDrafts drafts;

    private final Screen screen;

    private String screened(int customerId, String text) {
        Screened screened = this.screen.request(customerId, text);
        if (screened.refused()) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, screened.refusal());
        }
        return screened.text();
    }

    public LetterController(LetterTriage triage, LetterDrafts drafts, Screen screen) {
        this.screen = screen;
        this.triage = triage;
        this.drafts = drafts;
    }

    @PostMapping("/internal/letters/triage")
    public Triage triage(@RequestBody Letter letter) {
        // A letter is a customer's text too: the screen reads it before a model does. Nobody has read the customer's number yet.
        return this.triage.triage(letter.letterId(), screened(0, letter.text()));
    }

    /**
     * 200 with the draft; 409 when another request for the same letter is still drafting it after
     * nimbus.letters.wait-for-running, with the seconds after which asking again is worth it; 422 when
     * the letter's name was used for another request.
     */
    @PostMapping("/internal/letters/draft")
    public ResponseEntity<?> draft(@RequestBody DraftRequest request) {
        return switch (this.drafts.draft(request.letterId(), request.customerId(), screened(request.customerId(), request.question()))) {
            case Outcome.Drafted drafted -> ResponseEntity.ok(drafted.draft());
            case Outcome.Busy busy -> ResponseEntity.status(HttpStatus.CONFLICT).header("Retry-After", "5").body(busy);
            case Outcome.Mismatch mismatch -> ResponseEntity.status(422).body(mismatch);
        };
    }
}
