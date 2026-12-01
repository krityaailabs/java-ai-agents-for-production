package mobile.nimbus.assistant.credit;

import java.time.Instant;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import mobile.nimbus.assistant.assist.ToolRefusal;
import mobile.nimbus.assistant.credit.Credits.Credit;
import mobile.nimbus.assistant.loop.AgentLoop.Run;
import mobile.nimbus.assistant.loop.AgentLoop.StopReason;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.node.ObjectNode;

/**
 * What follows from a decision: the credit is written, the run goes on, the customer gets an
 * answer. Each of the steps looks at the row first and does only what the row says is still to
 * be done, so the whole thing can be asked for again after any failure.
 */
@Component
public class CreditDesk {

    private static final Logger log = LoggerFactory.getLogger(CreditDesk.class);

    /** The proposal is approved, and the credit is not known to be written. Asking again later is the way on. */
    public static class NotYetApplied extends RuntimeException {

        NotYetApplied(String message, Throwable cause) {
            super(message, cause);
        }

    }

    private final Credits credits;

    private final CreditWriter writer;

    private final CreditAgent agent;

    public CreditDesk(Credits credits, CreditWriter writer, CreditAgent agent) {
        this.credits = credits;
        this.writer = writer;
        this.agent = agent;
    }

    /**
     * Does what is still to be done for one proposal, and returns the proposal as it is afterwards.
     *
     * @throws NotYetApplied when the proposal is approved and billing did not confirm the credit
     */
    public Credit settle(String reference) {
        Credit one = this.credits.find(reference).orElseThrow();
        if (one.status().equals(Credits.REVERSING)) {
            // Section 17: the way back after the write. A new credit of the opposite amount, never a deletion.
            reverse(one);
            return this.credits.find(reference).orElseThrow();
        }
        if (one.status().equals(Credits.APPROVED)) {
            write(one);
            one = this.credits.find(reference).orElseThrow();
        }
        boolean closed = one.status().equals(Credits.APPLIED) || one.status().equals(Credits.REFUSED)
                || one.status().equals(Credits.REJECTED);
        if (closed && one.answer() == null) {
            // Whoever gets here first writes the answer down. Anybody else's answer is thrown away.
            Answer answer = answerFor(one);
            this.credits.answered(reference, answer.text(), answer.byTheModel(), Instant.now());
            one = this.credits.find(reference).orElseThrow();
        }
        return one;
    }

    private void write(Credit one) {
        try {
            this.writer.write(one);
        }
        catch (ToolRefusal no) {
            // Approved by a person, and still not allowed: the bill is not what it was when the proposal was made.
            log.warn("CREDIT {} was approved and then refused: {}", one.reference(), no.getMessage());
            this.credits.settled(one.reference(), Credits.REFUSED, no.getMessage(), Instant.now());
            return;
        }
        catch (CallNotPermittedException open) {
            // Writes have failed too often of late. This one was not tried at all, so nothing was written.
            log.warn("CREDIT {} is approved and was not tried: the breaker is open", one.reference());
            this.credits.notTried(one.reference(), Instant.now());
            throw new NotYetApplied("The credit " + one.reference() + " was not tried: the breaker is open", open);
        }
        catch (DeskWriter.NotStarted notStarted) {
            // Sure, and not a no: billing was not asked to write. The proposal stays approved, to be written later.
            log.warn("CREDIT {} is approved and was not written: not enough time was left", one.reference());
            this.credits.notStarted(one.reference(), Instant.now());
            throw new NotYetApplied("The credit " + one.reference() + " was not started", notStarted);
        }
        catch (DeskWriter.NotAllowed turnedAway) {
            // Sure, and not billing: the tools server turned the desk away. Nothing was written; a later try may have a new token.
            log.warn("CREDIT {} was not written: the tools server turned the desk away", one.reference());
            this.credits.notAllowed(one.reference(), Instant.now());
            throw new NotYetApplied("The tools server turned the desk away for " + one.reference(), turnedAway);
        }
        catch (RuntimeException unknown) {
            log.warn("CREDIT {} is approved and not known to be written: {}", one.reference(), unknown.toString());
            // The kind of failure goes into the trail. Its message stays in the log: it may name machines of ours.
            this.credits.notConfirmed(one.reference(), unknown.getClass().getSimpleName(), Instant.now());
            throw new NotYetApplied("Billing did not confirm the credit " + one.reference(), unknown);
        }
        this.credits.settled(one.reference(), Credits.APPLIED, null, Instant.now());
        log.info("CREDIT {} applied: {} rupees, bill {}, charge {}, customer {}, approved by {}", one.reference(), one.amount(),
                one.billId(), one.chargeCode(), one.customerId(), one.decidedBy());
    }

    private void reverse(Credit one) {
        try {
            this.writer.reverse(one);
        }
        catch (ToolRefusal no) {
            log.warn("CREDIT {} could not be taken back: {}", one.reference(), no.getMessage());
            this.credits.reversed(one.reference(), false, no.getMessage(), Instant.now());
            return;
        }
        catch (CallNotPermittedException open) {
            // As for a credit: not tried at all, so nothing was taken back. It stays "being taken back", for the job.
            log.warn("CREDIT {} is to be taken back and was not tried: the breaker is open", one.reference());
            this.credits.notTried(one.reference(), Instant.now());
            throw new NotYetApplied("Taking back " + one.reference() + " was not tried: the breaker is open", open);
        }
        catch (DeskWriter.NotStarted notStarted) {
            log.warn("CREDIT {} is to be taken back and was not started: not enough time was left", one.reference());
            this.credits.notStarted(one.reference(), Instant.now());
            throw new NotYetApplied("Taking back " + one.reference() + " was not started", notStarted);
        }
        catch (DeskWriter.NotAllowed turnedAway) {
            // Sure, and not billing: the tools server turned the desk away. Nothing was written; a later try may have a new token.
            log.warn("CREDIT {} was not written: the tools server turned the desk away", one.reference());
            this.credits.notAllowed(one.reference(), Instant.now());
            throw new NotYetApplied("The tools server turned the desk away for " + one.reference(), turnedAway);
        }
        catch (RuntimeException unknown) {
            log.warn("CREDIT {} is to be taken back and that is not known to be done: {}", one.reference(), unknown.toString());
            this.credits.notConfirmed(one.reference(), unknown.getClass().getSimpleName(), Instant.now());
            throw new NotYetApplied("Billing did not confirm taking back " + one.reference(), unknown);
        }
        this.credits.reversed(one.reference(), true, null, Instant.now());
        log.info("CREDIT {} taken back: {} rupees, bill {}, charge {}, asked by {}", one.reference(), one.amount(), one.billId(),
                one.chargeCode(), one.reversalBy());
    }

    /**
     * The run goes on: the model is told what was decided, and writes the answer. Its answer is
     * checked like any answer. If no answer comes of it that may be shown, the customer gets the
     * sentence of ours for this outcome. A credit that was written is never answered with "I could not finish".
     */
    private Answer answerFor(Credit one) {
        String run = this.credits.runOf(one.reference()).orElse("");
        // A credit that a person approved and the server then refused is told in our words only. The check on an
        // answer knows amounts, not meaning, and this is the outcome that a model is most likely to put too kindly.
        if (run.isEmpty() || one.status().equals(Credits.REFUSED)) {
            return new Answer(Credits.sentence(one), false);
        }
        try {
            Run after = this.agent.resume(run, told(one), event -> log.debug("EVENT {}", event));
            if (after.stop() == StopReason.ANSWERED) {
                return new Answer(after.answer(), true);
            }
            log.warn("CREDIT {} was decided and the run ended as {}. The customer gets our own sentence.", one.reference(), after.stop());
        }
        catch (RuntimeException broken) {
            log.error("CREDIT {} was decided and its run could not go on. The customer gets our own sentence.", one.reference(), broken);
        }
        return new Answer(Credits.sentence(one), false);
    }

    /**
     * @param byTheModel false when the text is a sentence of ours, because the model's answer could not be shown
     */
    private record Answer(String text, boolean byTheModel) {
    }

    /**
     * What the model is told about the decision, as the result of the call with which it proposed.
     * It is JSON, like the result of any tool, so the amount in it is an amount that the answer may repeat.
     */
    static String told(Credit one) {
        ObjectNode told = Credits.JSON.createObjectNode();
        told.put("decision", one.status().equals(Credits.REJECTED) ? "DECLINED" : "APPROVED");
        told.put("applied", one.status().equals(Credits.APPLIED));
        told.put("billId", one.billId()).put("chargeCode", one.chargeCode()).put("description", one.description());
        told.put("amount", one.amount());
        told.put("note", switch (one.status()) {
            case Credits.APPLIED -> "The credit will show on the customer's next bill.";
            // The adviser's own words. They were written for the customer, and they go to the model as they are.
            case Credits.REJECTED -> "Nothing was changed. The adviser's words for the customer: " + one.decidedNote();
            default -> throw new IllegalStateException("No decision to tell for the status " + one.status());
        });
        return told.toString();
    }

}
