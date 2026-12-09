package mobile.nimbus.assistant.letters;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.util.HexFormat;

import mobile.nimbus.assistant.letters.LetterRuns.Claim;
import mobile.nimbus.assistant.loop.AgentLoop;
import mobile.nimbus.assistant.loop.AgentLoop.Run;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * Drafts the answer to a billing letter with the self-service agent of section seven: the same
 * loop, the same tool, the same budgets and checks. The draft goes to an adviser, never to the
 * customer: the customer number is what the letter says, and nobody has checked who wrote it.
 */
@Service
public class LetterDrafts {

    private static final Logger log = LoggerFactory.getLogger(LetterDrafts.class);

    /** What the caller gets: a draft, word that another request for the same letter is at work, or a refusal. */
    public sealed interface Outcome {

        record Drafted(Draft draft) implements Outcome {
        }

        record Busy(String letterId, String since) implements Outcome {
        }

        /** The letter's name was used before for another customer or another question. */
        record Mismatch(String letterId) implements Outcome {
        }
    }

    /** What makes two requests for a letter the same request: the customer and the question. */
    static String fingerprint(int customerId, String question) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest((customerId + "\n" + question).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        }
        catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private final AgentLoop loop;

    private final LetterRuns runs;

    private final boolean oncePerLetter;

    private final Duration waitForRunning;

    public LetterDrafts(AgentLoop loop, JdbcClient jdbc, @Value("${nimbus.letters.once-per-letter}") boolean oncePerLetter,
            @Value("${nimbus.letters.claim-stale-after}") Duration staleAfter,
            @Value("${nimbus.letters.wait-for-running}") Duration waitForRunning) {
        this.loop = loop;
        this.runs = new LetterRuns(jdbc, staleAfter, Clock.systemUTC());
        this.oncePerLetter = oncePerLetter;
        this.waitForRunning = waitForRunning;
    }

    public Outcome draft(String letterId, int customerId, String question) {
        if (!this.oncePerLetter) {
            return new Outcome.Drafted(run(letterId, customerId, question));
        }
        Claim claim;
        try {
            // A request for a letter that another request is drafting waits for that draft.
            claim = this.runs.claimOrWait(letterId, fingerprint(customerId, question), this.waitForRunning);
        }
        catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for the draft of " + letterId, ex);
        }
        return switch (claim) {
            case Claim.Written written -> {
                log.info("DRAFT {} was written before: no new run", letterId);
                yield new Outcome.Drafted(written.draft());
            }
            case Claim.Other other -> {
                log.warn("DRAFT {} was asked for before with another customer or question: refused", letterId);
                yield new Outcome.Mismatch(letterId);
            }
            case Claim.Running running -> {
                log.info("DRAFT {} is still being written by another request since {}: no new run", letterId, running.since());
                yield new Outcome.Busy(letterId, running.since().toString());
            }
            case Claim.Mine mine -> {
                boolean kept = false;
                try {
                    Draft draft = run(letterId, customerId, question);
                    if (draft.stop().equals("ANSWERED")) {
                        kept = this.runs.written(draft, mine);
                        if (!kept) {
                            log.warn("DRAFT {}: a later request took the claim over, so this draft is not kept", letterId);
                        }
                    }
                    yield new Outcome.Drafted(draft);
                }
                finally {
                    if (!kept) {
                        // No answer, a failure of any kind, or a claim that is no longer ours: the next request may try again.
                        this.runs.giveBack(letterId, mine);
                    }
                }
            }
        };
    }

    private Draft run(String letterId, int customerId, String question) {
        log.info("DRAFT {} for customer {}: run started", letterId, customerId);
        Run run = this.loop.run(customerId, question);
        log.info("DRAFT {} for customer {}: {} after {} model calls in {} ms", letterId, customerId, run.stop(), run.modelCalls(),
                run.millis());
        return new Draft(letterId, customerId, run.stop().name(), run.answer(), run.modelCalls(), run.toolCalls(), run.millis(), false);
    }
}
