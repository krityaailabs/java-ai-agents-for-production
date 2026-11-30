package mobile.nimbus.assistant.credit;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;

import mobile.nimbus.assistant.credit.CreditController.Answer;
import mobile.nimbus.assistant.credit.CreditController.Request;
import mobile.nimbus.assistant.guard.Screen;
import mobile.nimbus.assistant.guard.Screened;
import mobile.nimbus.assistant.loop.AgentLoop.Run;
import mobile.nimbus.assistant.loop.AgentLoop.StopReason;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * Section 17. A request for a credit that the app has named, with the header Idempotency-Key. The
 * app sends the same name again when it got no answer: the connection broke, the instance died, the
 * phone went into a tunnel. Each name of a customer is one run. A second request with the name gets
 * what the first one came to; while the first one still works, it is told to ask again; and if the
 * first one's instance died, the second request finishes the run itself, from where it was written
 * down. A request without the header is answered as before.
 */
@RestController
public class SameRequest {

    /** The status of an answer to a request that the job ended without an answer: send it again, under a new key. */
    static final String NOT_ANSWERED = "NOT_ANSWERED";

    private static final Logger log = LoggerFactory.getLogger(SameRequest.class);

    private final CreditAgent agent;

    private final Runs runs;

    private final Credits credits;

    /** How often one run may be taken over, by the job or by a request like this one: one limit for both. */
    private final int maxAttempts;

    /** Section 21: the same screen as the door without the header. This is the door the app uses. */
    private final Screen screen;

    public SameRequest(CreditAgent agent, Runs runs, Credits credits,
            @org.springframework.beans.factory.annotation.Value("${nimbus.credits.runs.max-attempts}") int maxAttempts, Screen screen) {
        this.screen = screen;
        this.agent = agent;
        this.runs = runs;
        this.credits = credits;
        this.maxAttempts = maxAttempts;
    }

    @PostMapping(path = "/credits", headers = "Idempotency-Key")
    public ResponseEntity<?> ask(@RequestBody Request request, @RequestHeader("Idempotency-Key") String key) {
        // Screened before anything is kept under the key: the row, the fingerprint and the run get what the screen let through.
        Screened screened = this.screen.request(request.customerId(), request.request());
        if (screened.refused()) {
            return ResponseEntity.unprocessableEntity().body(new Answer(null, CreditController.REFUSED, screened.refusal()));
        }
        if (key.isBlank() || key.length() > 80 || key.chars().anyMatch(Character::isISOControl)) {
            return ResponseEntity.badRequest().body(ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST,
                    "An Idempotency-Key is one line of at most 80 characters."));
        }
        String hash = fingerprint(new Request(request.customerId(), screened.text()));
        String runId = java.util.UUID.randomUUID().toString();
        String owner = Runs.newOwner();
        try {
            this.runs.start(runId, request.customerId(), key, hash, owner);
        }
        catch (DuplicateKeyException sentBefore) {
            return again(request, screened, key, hash);
        }
        log.info("REQUEST {} of customer {} is run {}", key, request.customerId(), runId);
        CreditAgent.Handled handled;
        try {
            handled = this.agent.handle(runId, owner, request.customerId(), screened, event -> log.debug("EVENT {}", event));
        }
        catch (mobile.nimbus.assistant.loop.Checkpoints.Lost lost) {
            // This instance was too slow, and another one took the run over. The app asks again with its key.
            return stillRunning();
        }
        return answered(handled.reference(), handled.run());
    }

    /** Section 21: a run that a kill switch stopped is answered like a shut door: 503, and nothing waits. */
    private ResponseEntity<?> answered(String reference, Run run) {
        if (run.stop() == StopReason.SWITCHED_OFF) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(new Answer(null, CreditController.SWITCHED_OFF, run.answer()));
        }
        return ResponseEntity.ok(answer(reference, run.answer()));
    }

    private static ResponseEntity<ProblemDetail> stillRunning() {
        return ResponseEntity.status(HttpStatus.CONFLICT).header("Retry-After", "2").body(ProblemDetail.forStatusAndDetail(
                HttpStatus.CONFLICT, "This request is still being answered. Ask again in a moment, with the same key."));
    }

    /** The same name again. What becomes of it depends on what became of the first request. */
    private ResponseEntity<?> again(Request request, Screened screened, String key, String hash) {
        Map.Entry<Runs.Kept, String> first = this.runs.byKey(request.customerId(), key).orElseThrow();
        Runs.Kept kept = first.getKey();
        if (!hash.equals(first.getValue())) {
            // The same name for another request is the app's mistake. Answering it with the first request's outcome would hide it.
            return ResponseEntity.unprocessableEntity().body(ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_ENTITY,
                    "This Idempotency-Key was used for another request."));
        }
        if (!kept.status().equals("RUNNING")) {
            log.info("REQUEST {} of customer {} again: run {} is {}, answered as it was", key, request.customerId(), kept.id(), kept.status());
            if (kept.status().equals("WAITING")) {
                // A proposal may have been decided since: the customer reads what is true now, as with the reference.
                String now = this.credits.find(kept.id()).map(one -> one.answer() != null && !one.status().startsWith("REVERS")
                        ? one.answer() : Credits.sentence(one)).orElse(kept.answer());
                return ResponseEntity.ok(answer(kept.id(), now));
            }
            if (CreditAgent.NOT_ANSWERED.equals(kept.answer())) {
                // The job ended this run without an answer. The app is to send the request again, under a new key.
                return ResponseEntity.ok(new Answer(null, NOT_ANSWERED, kept.answer()));
            }
            if (StopReason.SWITCHED_OFF.name().equals(kept.stop())) {
                // Section 21: a kill switch stopped this run. "Switched off at the moment" was true then, and must not be
                // this key's answer for ever: it was not answered, nothing was changed, and the app sends it again.
                return ResponseEntity.ok(new Answer(null, NOT_ANSWERED, CreditAgent.NOT_ANSWERED));
            }
            return ResponseEntity.ok(answer(null, kept.answer()));
        }
        Optional<Runs.Kept> mine = this.runs.takeOver(kept.id(), Instant.now());
        if (mine.isEmpty()) {
            // The first request is still at work, here or on another instance. Its answer will be there.
            log.info("REQUEST {} of customer {} again while run {} works", key, request.customerId(), kept.id());
            return stillRunning();
        }
        // The first request's instance died with the run half done. This request finishes it.
        log.info("REQUEST {} of customer {} again: run {} was left half done, and this request goes on with it", key,
                request.customerId(), kept.id());
        if (mine.get().attempts() > this.maxAttempts) {
            // Taken over too often, by the job or by requests with this key: the limit of the job holds here too.
            log.warn("REQUEST {} of customer {} again: run {} was taken over {} times; it is ended", key, request.customerId(),
                    kept.id(), mine.get().attempts() - 1);
            this.agent.giveUp(mine.get());
            return again(request, screened, key, hash);
        }
        try {
            if (mine.get().state().isEmpty()) {
                // It died before its first step was written: nothing was done, so the run starts from the beginning.
                CreditAgent.Handled handled = this.agent.handle(kept.id(), mine.get().owner(), request.customerId(), screened,
                        event -> log.debug("EVENT {}", event));
                return answered(handled.reference(), handled.run());
            }
            Run run = this.agent.goOn(mine.get(), event -> log.debug("EVENT {}", event));
            return answered(run.stop() == StopReason.WAITING ? kept.id() : null, run);
        }
        catch (mobile.nimbus.assistant.loop.Checkpoints.Lost lost) {
            // Taken over once more, by the job or by another request with this key: that one answers.
            return stillRunning();
        }
        catch (RuntimeException broken) {
            // This execution broke. Its lease runs out, and the run is taken over again, up to the limit; the app asks again.
            log.error("REQUEST {} of customer {}: run {} broke again", key, request.customerId(), kept.id(), broken);
            return stillRunning();
        }
    }

    private Answer answer(String reference, String text) {
        String status = reference == null ? CreditController.ANSWERED
                : this.credits.find(reference).map(Credits.Credit::status).orElse(Credits.WAITING);
        return new Answer(reference, status, text);
    }

    /** What the request said, as a fingerprint: the same name with other words is another request. */
    static String fingerprint(Request request) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest((request.customerId() + "\n" + request.request()).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        }
        catch (NoSuchAlgorithmException never) {
            throw new IllegalStateException(never);
        }
    }

}
