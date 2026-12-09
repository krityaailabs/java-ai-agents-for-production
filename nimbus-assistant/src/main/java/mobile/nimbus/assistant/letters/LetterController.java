package mobile.nimbus.assistant.letters;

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

    public LetterController(LetterTriage triage, LetterDrafts drafts) {
        this.triage = triage;
        this.drafts = drafts;
    }

    @PostMapping("/internal/letters/triage")
    public Triage triage(@RequestBody Letter letter) {
        return this.triage.triage(letter.letterId(), letter.text());
    }

    @PostMapping("/internal/letters/draft")
    public Draft draft(@RequestBody DraftRequest request) {
        return this.drafts.draft(request.letterId(), request.customerId(), request.question());
    }
}
