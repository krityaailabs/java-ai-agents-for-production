package mobile.nimbus.assistant.credit;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import mobile.nimbus.assistant.credit.CreditAgent.Handled;
import mobile.nimbus.assistant.guard.Screen;
import mobile.nimbus.assistant.guard.WorksWithoutAModel;
import mobile.nimbus.assistant.guard.Screened;
import mobile.nimbus.assistant.loop.AgentLoop.Run;
import mobile.nimbus.assistant.loop.AgentLoop.StopReason;
import mobile.nimbus.assistant.replay.ReplayServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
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
     * @param status WAITING while a person decides, and then what was decided; ANSWERED for a request that needed nobody;
     *        DUPLICATE for a request that found another proposal open for the same charge
     */
    public record Answer(String reference, String status, String answer) {
    }

    static final String ANSWERED = "ANSWERED";

    /** A request that a kill switch stopped while it ran. Nothing waits for a person. */
    static final String SWITCHED_OFF = "SWITCHED_OFF";

    /** A request that the screen did not let through. Nothing was run, kept or sent. */
    static final String REFUSED = "REFUSED";

    private final CreditAgent agent;

    private final Credits credits;

    private final CreditAudit audit;

    private final CreditDesk desk;

    private final Optional<ReplayServer> replay;

    /** Section 17: the runs while they work. */
    @org.springframework.beans.factory.annotation.Autowired
    private Runs runs;

    private final Screen screen;

    public CreditController(CreditAgent agent, Credits credits, CreditAudit audit, CreditDesk desk,
            Optional<ReplayServer> replay, Screen screen) {
        this.screen = screen;
        this.audit = audit;
        this.agent = agent;
        this.desk = desk;
        this.credits = credits;
        this.replay = replay;
    }

    @PostMapping("/credits")
    public ResponseEntity<Answer> ask(@RequestBody Request request) {
        // What the customer wrote is kept, shown to an adviser and sent to the provider. It is screened first.
        Screened screened = this.screen.request(request.customerId(), request.request());
        if (screened.refused()) {
            return ResponseEntity.unprocessableEntity().body(new Answer(null, REFUSED, screened.refusal()));
        }
        Handled handled = handle(request.customerId(), screened);
        if (handled.run().stop() == StopReason.SWITCHED_OFF) {
            // A switch stopped the run half way: nothing waits, and the app is told so, like at a shut door.
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(new Answer(null, SWITCHED_OFF, handled.run().answer()));
        }
        // A request that waits says so, and one that found another proposal open for its charge says that (section 17).
        String status = handled.reference() == null ? ANSWERED
                : this.credits.find(handled.reference()).map(Credits.Credit::status).orElse(Credits.WAITING);
        return ResponseEntity.ok(new Answer(handled.reference(), status, handled.run().answer()));
    }

    /** What has become of a request that waits. Asked by the app, with the reference the customer was given. */
    @WorksWithoutAModel
    @GetMapping("/credits/{reference}")
    public ResponseEntity<Answer> status(@PathVariable String reference, @RequestParam int customerId) {
        // A reference of another customer gets the same answer as a reference that does not exist.
        return this.credits.find(reference)
            .filter(one -> one.customerId() == customerId)
            .map(one -> ResponseEntity.ok(new Answer(one.reference(), one.status(),
                    // A credit that is being taken back, or was, is told in our words: the answer of the time is out of date.
                    one.answer() != null && !one.status().startsWith("REVERS") ? one.answer() : Credits.sentence(one))))
            .orElseGet(() -> ResponseEntity.notFound().build());
    }

    /** Everything that waits for a decision, oldest first. For the advisers' screen, not for the app. */
    @WorksWithoutAModel
    @GetMapping("/internal/credits")
    public List<Credits.Credit> waiting() {
        return this.credits.waiting();
    }

    /**
     * Everything about one proposal: the row, and its audit trail.
     *
     * @param chain "intact" when every entry of the trail fits the one before it; otherwise where it stops fitting
     */
    public record Story(Credits.Credit credit, List<CreditAudit.Entry> trail, String chain) {
    }

    /** The story of one proposal, for whoever has to answer for it later. Not for the app. */
    @WorksWithoutAModel
    @GetMapping("/internal/credits/{reference}")
    public ResponseEntity<Story> story(@PathVariable String reference) {
        return this.credits.find(reference)
            .map(one -> ResponseEntity.ok(new Story(one, this.audit.of(reference),
                    this.audit.firstBroken(reference).map(entry -> "broken at entry " + entry).orElse("intact"))))
            .orElseGet(() -> ResponseEntity.notFound().build());
    }

    /**
     * What an adviser decided.
     *
     * @param approve yes or no. It must be there: a request that leaves it out, or spells it another way, decides nothing.
     * @param by must be left out. Who decides is the adviser whose token came with the request; a
     *        request that names somebody is refused, so that no screen believes it chose the name.
     * @param note with a no, the sentence for the customer; with a yes, anything worth keeping, or nothing
     */
    public record Decision(Boolean approve, String by, String note) {
    }

    /**
     * What came of a decision.
     *
     * @param yours false when the proposal had been decided or closed before this request arrived
     */
    public record Decided(boolean yours, Credits.Credit credit) {
    }

    /**
     * An adviser's yes or no to one proposal. One request decides. Every other request learns what was decided.
     * Only a request with an adviser's token gets this far (see {@link Advisers}): without one it was answered 401,
     * with a token that lacks the scope 403.
     */
    @WorksWithoutAModel
    @PostMapping("/internal/credits/{reference}/decision")
    public ResponseEntity<?> decide(@PathVariable String reference, @RequestBody Decision decision, @AuthenticationPrincipal Jwt adviser) {
        if (adviser == null) {
            // Reached only if somebody changes the filter chain so that it lets this address through.
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        if (decision.by() != null) {
            return ResponseEntity.unprocessableEntity().body(ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_ENTITY,
                    "Who decides is the adviser who logged in. Leave out \"by\"."));
        }
        // The login is written into billing's row beside the name of our client: one line of at most 60 characters.
        String by = adviser.getSubject();
        boolean named = by != null && !by.isBlank() && by.length() <= 60 && by.chars().noneMatch(Character::isISOControl);
        boolean noted = decision.note() != null && !decision.note().isBlank();
        if (decision.approve() == null || !named || (!decision.approve() && !noted) || (noted && decision.note().length() > 300)) {
            // Nobody decides without a name, and nobody says no without a sentence for the customer.
            return ResponseEntity.unprocessableEntity().build();
        }
        if (this.credits.find(reference).isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        Instant now = Instant.now();
        // First the proposals whose time is up, so that an old one answers "expired" and not "still waiting".
        this.credits.expire(now);
        // The trail says where the name came from, so that nobody reads more or less into it later.
        String identity = "the login in a token from " + adviser.getIssuer() + ", scope "
                + String.join(" ", Objects.requireNonNullElse(adviser.getClaimAsStringList("scope"), List.of()));
        boolean yours = this.credits.decide(reference, decision.approve(), by, identity,
                noted ? decision.note().strip() : null, now);
        Credits.Credit after = this.credits.find(reference).orElseThrow();
        if (!yours) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(new Decided(false, after));
        }
        log.info("CREDIT {} {} by {}: {} rupees, bill {}, charge {}, customer {}", reference, after.status(),
                after.decidedBy(), after.amount(), after.billId(), after.chargeCode(), after.customerId());
        try {
            // The decision is written down. Now what follows from it: the credit, and the answer to the customer.
            return ResponseEntity.ok(new Decided(true, this.desk.settle(reference)));
        }
        catch (CreditDesk.NotYetApplied later) {
            // The decision stands. What follows from it has not happened yet, and can be asked for again.
            return ResponseEntity.status(HttpStatus.ACCEPTED).body(new Decided(true, this.credits.find(reference).orElseThrow()));
        }
    }

    /**
     * Does whatever is still to be done for a proposal that has been decided: write the credit,
     * answer the customer. It may be called any number of times, by anybody who operates the service.
     */
    @WorksWithoutAModel
    @PostMapping("/internal/credits/{reference}/settle")
    public ResponseEntity<Credits.Credit> settle(@PathVariable String reference) {
        if (this.credits.find(reference).isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        try {
            return ResponseEntity.ok(this.desk.settle(reference));
        }
        catch (CreditDesk.NotYetApplied later) {
            return ResponseEntity.status(HttpStatus.ACCEPTED).body(this.credits.find(reference).orElseThrow());
        }
    }

    /** Closes the proposals that nobody decided on in time. Runs again and again while the service is up, on every instance. */
    @Scheduled(fixedDelayString = "${nimbus.credits.sweep-every}", initialDelayString = "${nimbus.credits.sweep-every}")
    public void sweep() {
        int closed = this.credits.expire(Instant.now());
        if (closed > 0) {
            log.info("CREDIT {} proposals expired: nobody decided in time", closed);
        }
    }

    /** Section 17: this request's run was taken over by another execution, which will give the answer. */
    @org.springframework.web.bind.annotation.ExceptionHandler(mobile.nimbus.assistant.loop.Checkpoints.Lost.class)
    public ResponseEntity<ProblemDetail> lost(mobile.nimbus.assistant.loop.Checkpoints.Lost lost) {
        // No Retry-After: without a key, asking again is a new request, the very thing a takeover is there to avoid.
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE,
                "This request is being finished by another part of the service. Without an Idempotency-Key it cannot be "
                        + "asked for again: sent again, it is a new request."));
    }

    /** Section 17: a run of the credit agent as it is kept while it works, and what it came to. For operators. */
    @WorksWithoutAModel
    @GetMapping("/internal/credits/runs/{id}")
    public ResponseEntity<Runs.Kept> run(@PathVariable String id) {
        return this.runs.find(id)
            // The text of a run that still works is the customer's conversation: its length is enough here.
            .map(kept -> new Runs.Kept(kept.id(), kept.customerId(), kept.status(), kept.state().length() + " characters",
                    kept.owner(), kept.attempts(), kept.stop(), kept.answer()))
            .map(ResponseEntity::ok)
            .orElseGet(() -> ResponseEntity.notFound().build());
    }

    /** Section 17. Why an adviser takes a credit back: a sentence for the customer. */
    public record Reversal(String note) {
    }

    /**
     * Section 17. An adviser takes back a credit that was written: the way back after the step that cannot be undone. Only
     * an adviser who logged in, with the scope for deciding (see {@link Advisers}). One request decides; the others get 409.
     */
    @WorksWithoutAModel
    @PostMapping("/internal/credits/{reference}/reversal")
    public ResponseEntity<?> reverse(@PathVariable String reference, @RequestBody Reversal reversal, @AuthenticationPrincipal Jwt adviser) {
        if (adviser == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        // The login is written into billing's row, as for a decision: one line of at most 60 characters.
        String by = adviser.getSubject();
        if (by == null || by.isBlank() || by.length() > 60 || by.chars().anyMatch(Character::isISOControl)) {
            return ResponseEntity.unprocessableEntity().build();
        }
        if (reversal.note() == null || reversal.note().isBlank() || reversal.note().length() > 300) {
            return ResponseEntity.unprocessableEntity().body(ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_ENTITY,
                    "Taking a credit back needs a sentence for the customer, at most 300 characters."));
        }
        if (this.credits.find(reference).isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        String identity = "the login in a token from " + adviser.getIssuer() + ", scope "
                + String.join(" ", Objects.requireNonNullElse(adviser.getClaimAsStringList("scope"), List.of()));
        boolean yours = this.credits.reverse(reference, by, identity, reversal.note().strip(), Instant.now());
        if (!yours) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(new Decided(false, this.credits.find(reference).orElseThrow()));
        }
        log.info("CREDIT {} to be taken back, asked by {}", reference, adviser.getSubject());
        try {
            Credits.Credit after = this.desk.settle(reference);
            // Billing refused it: the credit stands, and the row is back to APPLIED. The request was this adviser's, and
            // it did not happen: 409, with the row that says so.
            return ResponseEntity.status(after.status().equals(Credits.APPLIED) ? HttpStatus.CONFLICT : HttpStatus.OK)
                .body(new Decided(true, after));
        }
        catch (CreditDesk.NotYetApplied later) {
            return ResponseEntity.status(HttpStatus.ACCEPTED).body(new Decided(true, this.credits.find(reference).orElseThrow()));
        }
    }

    /** Section 17: approved credits that the job tried as often as it may, and that a person must now look at. */
    @WorksWithoutAModel
    @GetMapping("/internal/credits/stuck")
    public List<Credits.Credit> leftForAPerson(@org.springframework.beans.factory.annotation.Value("${nimbus.credits.stuck.max-tries}") int maxTries) {
        return this.credits.leftForAPerson(maxTries);
    }

    /** The whole record of the run, for the people who operate the service. Not for the app. */
    @PostMapping("/internal/credits/runs")
    public ResponseEntity<?> explain(@RequestBody Request request, @RequestParam(defaultValue = "1") int take) {
        // The same screen as the app's door: a second door without it would be the way round it.
        Screened screened = this.screen.request(request.customerId(), request.request());
        if (screened.refused()) {
            return ResponseEntity.unprocessableEntity().body(new Answer(null, REFUSED, screened.refusal()));
        }
        // With recordings, ?take=2 is the model's second answer to the same request.
        return ResponseEntity.ok(this.replay.map(server -> server.withTake(take, false, () -> handle(request.customerId(), screened).run()))
            .orElseGet(() -> handle(request.customerId(), screened).run()));
    }

    private Handled handle(int customerId, Screened screened) {
        return this.agent.handle(customerId, screened, event -> log.debug("EVENT {}", event));
    }

}
