package mobile.nimbus.tools;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;

import mobile.nimbus.tools.Billing.Charge;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.mcp.annotation.McpMeta;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpTool.McpAnnotations;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Credits. The first tool of this server that changes data. What may be credited is decided
 * here, in code, for every caller: a host's model can be talked into asking for anything.
 */
@Component
public class CreditTools {

    private static final Logger log = LoggerFactory.getLogger(CreditTools.class);

    private final Billing billing;

    /** The largest credit that can be given through this server, in rupees. Anything above is a person's work from the start. */
    private final BigDecimal maxAmount;

    /**
     * The longest that one write to billing can take: the time to connect and the time to wait for an answer. A
     * write is not started with less time than this left before the host stops waiting (section 17).
     */
    private final Duration writeTakes;

    public CreditTools(Billing billing, @Value("${nimbus.tools.credits.max-amount}") BigDecimal maxAmount,
            @Value("${nimbus.tools.credits.write-takes-at-most}") Duration writeTakes) {
        this.billing = billing;
        this.maxAmount = maxAmount;
        this.writeTakes = writeTakes;
    }

    /** What a host is told when there is not enough of its time left to write. It is a no that is sure of itself. */
    static final String NO_TIME = "There is not enough time left to write this credit. Nothing was written.";

    /**
     * Refuses to go on when the host will have stopped waiting before a write could end. Billing then has
     * nothing: the host is told so for sure, instead of hearing nothing while a write lands behind its back.
     */
    private void inTime(long waitsUntil, String reference, String before) {
        inTime(waitsUntil, reference, before, "applyCredit", NO_TIME);
    }

    /** Section 17: the same for another tool that writes, with its own name and its own sentence. */
    private void inTime(long waitsUntil, String reference, String before, String tool, String noTime) {
        if (waitsUntil == Long.MAX_VALUE) {
            // The host said nothing about its wait.
            return;
        }
        long left = waitsUntil - System.nanoTime();
        if (left < this.writeTakes.toNanos()) {
            log.warn("TOOL {} not started ({}): {} ms left of the host's wait, a write can take {} ms, reference {}",
                    tool, before, left / 1_000_000, this.writeTakes.toMillis(), reference);
            throw new Refusal(noTime);
        }
    }

    /** What was credited. It has no number of billing's in it: the caller's model reads this, and needs none. */
    public record Applied(int billId, String chargeCode, String description, BigDecimal amount, String status) {
    }

    @McpTool(name = "applyCredit", title = "Apply a credit",
            description = "Credit one charge of one of the customer's bills, in full or in part. The credit is written "
                    + "to billing at once and shows on the customer's next bill. Amounts are in Indian rupees.",
            generateOutputSchema = true,
            annotations = @McpAnnotations(readOnlyHint = false, destructiveHint = false, idempotentHint = true,
                    openWorldHint = false))
    public Applied applyCredit(@McpToolParam(description = "The bill id, a five-digit number such as 90311") int billId,
            @McpToolParam(description = "The code of the charge on that bill, such as ROAM") String chargeCode,
            @McpToolParam(description = "The amount to credit, in rupees. At most the amount of the charge.") BigDecimal amount,
            @McpToolParam(description = "Why, in one sentence, for the record") String reason, McpMeta meta) {
        // The host's wait began before this line, so this is a little later than the host's own end. The margin that
        // the host keeps for the way back covers that.
        long waitsUntil = Caller.waitsUntil(meta, System.nanoTime());
        int customerId = Caller.customer(meta);
        // A token says which host asks. Who agreed to the credit is a person, and the host has to name them.
        String approvedBy = Caller.approver(meta);
        String reference = Caller.reference(meta);
        log.info("TOOL applyCredit(billId={}, chargeCode={}, amount={}) for customer {}, asked by {}, approved by {}, reference {}",
                billId, chargeCode, amount, customerId, Caller.host(), approvedBy, reference);
        // First: is this the second try for a credit that billing already has? Then it is answered as it was the first
        // time. The rules were asked when it was written, and a bill that has changed since cannot make it unwritten.
        inTime(waitsUntil, reference, "before asking billing");
        Charge had = had(customerId, billId, reference);
        if (had != null) {
            log.info("CREDIT of {} on bill {} line {} ({}) for customer {} was in billing already, reference {}", had.amount(),
                    billId, had.lineNo(), had.code(), customerId, reference);
            return new Applied(billId, had.code(), had.description(), had.amount(), "APPLIED");
        }
        Charge charge = allowed(customerId, billId, chargeCode, amount, reason, reference);
        // 399, 399.0 and 399.00 are one amount. From here on it is written one way.
        BigDecimal rupees = amount.setScale(2);
        // The reads before the write took time. The write starts only if it can end before the host stops waiting.
        inTime(waitsUntil, reference, "before writing");
        try {
            this.billing.credit(billId, charge.lineNo(), rupees, reason.strip(), Caller.host() + " for " + approvedBy, reference);
        }
        catch (Billing.NotTaken no) {
            // Billing read the request and said no. That is an answer, and asking again would get the same one.
            log.warn("TOOL applyCredit: billing did not take the credit with reference {}: {}", reference, no.getMessage());
            throw new Refusal("Billing did not take this credit. Nothing was written.");
        }
        catch (RuntimeException failed) {
            // Billing did not say yes. Whether it wrote the credit before it failed, nobody here knows.
            log.error("TOOL applyCredit failed", failed);
            throw new Refusal(BillTools.UNAVAILABLE);
        }
        log.info("CREDIT of {} on bill {} line {} ({}) for customer {} is in billing, asked by {}, approved by {}, reference {}",
                rupees, billId, charge.lineNo(), charge.code(), customerId, Caller.host(), approvedBy, reference);
        return new Applied(billId, charge.code(), charge.description(), rupees, "APPLIED");
    }

    /** Section 17: what was taken back. */
    public record Reversed(int billId, String chargeCode, BigDecimal amount, String status) {
    }

    /** The sentence for a reversal that billing read and refused. Nothing was changed. */
    /** Section 17: what a host is told when there is not enough of its time left to take a credit back. */
    static final String NO_TIME_TO_REVERSE = "There is not enough time left to take this credit back. Nothing was changed.";

    static final String NOT_REVERSED = "Billing has no credit under this reference on this bill that can still be taken back. Nothing was changed.";

    @McpTool(name = "reverseCredit", title = "Take back a credit",
            description = "Take back a credit that was written under the reference of this request, with a credit of the "
                    + "opposite amount on the same charge. Nothing is deleted. Asking again changes nothing more.",
            generateOutputSchema = true,
            annotations = @McpAnnotations(readOnlyHint = false, destructiveHint = false, idempotentHint = true,
                    openWorldHint = false))
    public Reversed reverseCredit(@McpToolParam(description = "The bill id of the credit, a five-digit number such as 90311") int billId,
            @McpToolParam(description = "Why, in one sentence, for the record") String reason, McpMeta meta) {
        long waitsUntil = Caller.waitsUntil(meta, System.nanoTime());
        int customerId = Caller.customer(meta);
        String approvedBy = Caller.approver(meta);
        // The reference of the credit to take back. The reversal is named after it, so a second try is the same reversal.
        String reference = Caller.reference(meta);
        log.info("TOOL reverseCredit(billId={}) for customer {}, asked by {}, approved by {}, reference {}", billId, customerId,
                Caller.host(), approvedBy, reference);
        if (reason == null || reason.isBlank() || reason.length() > 200) {
            throw new Refusal("The reason must be one sentence of at most 200 characters");
        }
        List<Charge> charges;
        try {
            charges = this.billing.charges(billId);
        }
        catch (RuntimeException failed) {
            log.error("TOOL reverseCredit could not read the bill", failed);
            throw new Refusal(BillTools.UNAVAILABLE);
        }
        if (charges.isEmpty() || charges.getFirst().customerId() != customerId) {
            throw new Refusal("This customer has no bill with id " + billId);
        }
        // The line of the credit, which is the line of its reversal: read before the write, so that nothing is asked of
        // billing after it, and the write is the last call that the time left was checked for.
        int line = lineOf(billId, reference);
        Charge charge = charges.stream().filter(one -> one.lineNo() == line).findFirst().orElse(null);
        inTime(waitsUntil, reference, "before taking back", "reverseCredit", NO_TIME_TO_REVERSE);
        Billing.Credited back;
        try {
            back = this.billing.reverse(billId, reference, reason.strip(), Caller.host() + " for " + approvedBy, reference + "/reversal");
        }
        catch (Billing.NotTaken no) {
            log.warn("TOOL reverseCredit: billing did not take back reference {}: {}", reference, no.getMessage());
            throw new Refusal(NOT_REVERSED);
        }
        catch (RuntimeException failed) {
            log.error("TOOL reverseCredit failed", failed);
            throw new Refusal(BillTools.UNAVAILABLE);
        }
        log.info("CREDIT {} on bill {} taken back by reference {}, asked by {}, approved by {}", back.amount(), billId,
                back.reference(), Caller.host(), approvedBy);
        return new Reversed(billId, charge == null ? null : charge.code(), back.amount(), "REVERSED");
    }

    /** The line of the row that billing has under this reference, or 0. */
    private int lineOf(int billId, String reference) {
        try {
            return this.billing.written(billId, reference).map(Charge::lineNo).orElse(0);
        }
        catch (RuntimeException failed) {
            return 0;
        }
    }

    /** The credit that billing has under this reference for this customer, or null. Billing not answering is not "no". */
    private Charge had(int customerId, int billId, String reference) {
        try {
            return this.billing.written(billId, reference).filter(charge -> charge.customerId() == customerId).orElse(null);
        }
        catch (RuntimeException failed) {
            log.error("TOOL applyCredit could not ask billing what it has", failed);
            throw new Refusal(BillTools.UNAVAILABLE);
        }
    }

    /** A credit that could be given: the charge as billing has it, and what is asked for. Nothing has been written. */
    public record Proposal(int billId, String chargeCode, String description, BigDecimal chargeAmount, BigDecimal amount,
            String reason) {
    }

    @McpTool(name = "proposeCredit", title = "Propose a credit",
            description = "Propose a credit for one charge of one of the customer's bills, in full or in part. "
                    + "This changes nothing: every proposal goes to a person at Nimbus, who decides. "
                    + "Amounts are in Indian rupees.",
            generateOutputSchema = true,
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true,
                    openWorldHint = false))
    public Proposal proposeCredit(@McpToolParam(description = "The bill id, a five-digit number such as 90311") int billId,
            @McpToolParam(description = "The code of the charge on that bill, such as ROAM") String chargeCode,
            @McpToolParam(description = "The amount to credit, in rupees. At most the amount of the charge.") BigDecimal amount,
            @McpToolParam(description = "Why, in one sentence, for the person who decides") String reason, McpMeta meta) {
        int customerId = Caller.customer(meta);
        log.info("TOOL proposeCredit(billId={}, chargeCode={}, amount={}) for customer {}, asked by {}", billId, chargeCode,
                amount, customerId, Caller.host());
        // The same rules as for writing a credit. A proposal that breaks one never reaches a person.
        Charge charge = allowed(customerId, billId, chargeCode, amount, reason);
        return new Proposal(billId, charge.code(), charge.description(), charge.amount(), amount.setScale(2), reason.strip());
    }

    /**
     * The rules for a credit, which hold whoever asks: the bill is the customer's, the charge is
     * on it, tax is not credited by itself, and the amount is more than nothing, not more than
     * the charge, together with earlier credits on it not more than the charge, and not more than
     * this server gives. A refusal is a sentence for the caller's model.
     */
    Charge allowed(int customerId, int billId, String chargeCode, BigDecimal amount, String reason) {
        return allowed(customerId, billId, chargeCode, amount, reason, null);
    }

    /**
     * @param reference the caller's reference for this credit, or null for a proposal. A credit that billing has under
     *        this same reference is this credit, tried a second time, and is not counted against it.
     */
    Charge allowed(int customerId, int billId, String chargeCode, BigDecimal amount, String reason, String reference) {
        List<Charge> charges;
        try {
            charges = this.billing.charges(billId);
        }
        catch (RuntimeException failed) {
            log.error("TOOL credit check failed", failed);
            throw new Refusal(BillTools.UNAVAILABLE);
        }
        // A bill of somebody else gets the same answer as a bill that does not exist.
        if (charges.isEmpty() || charges.getFirst().customerId() != customerId) {
            throw new Refusal("This customer has no bill with id " + billId);
        }
        if (chargeCode == null || chargeCode.isBlank()) {
            throw new Refusal("Name the charge by its code, as it is on the bill");
        }
        List<Charge> named = charges.stream().filter(charge -> charge.code().equalsIgnoreCase(chargeCode.strip())).toList();
        if (named.size() != 1) {
            throw new Refusal(named.isEmpty() ? "Bill " + billId + " has no charge with the code " + chargeCode
                    : "Bill " + billId + " has more than one charge with the code " + chargeCode
                            + ". An adviser must look at this one.");
        }
        Charge charge = named.getFirst();
        if (charge.code().equals("TAX")) {
            throw new Refusal("Tax is not credited by itself. Billing works it out again on the next bill.");
        }
        // 100.000 is 100 written with too many noughts, and is taken. 100.005 is not an amount of money.
        if (amount == null || amount.signum() <= 0 || amount.stripTrailingZeros().scale() > 2 || amount.compareTo(charge.amount()) > 0) {
            throw new Refusal("The amount must be more than 0 and at most " + charge.amount() + ", the amount of the charge "
                    + charge.code() + ", with no more than two decimal places");
        }
        // At most the charge, also all credits on it together. Two proposals for one charge are two references, and a
        // reference protects only what it names. This check gives the model an early, readable no. Billing holds the
        // same rule under a lock on the line, so two writes that both pass here cannot both be written.
        BigDecimal earlier;
        try {
            earlier = this.billing.creditsOn(billId, charge.lineNo())
                .stream()
                .filter(credit -> reference == null || !reference.equals(credit.reference()))
                .map(Billing.Credited::amount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        }
        catch (RuntimeException failed) {
            log.error("TOOL credit check failed", failed);
            throw new Refusal(BillTools.UNAVAILABLE);
        }
        if (earlier.add(amount).compareTo(charge.amount()) > 0) {
            throw new Refusal("The charge " + charge.code() + " on bill " + billId + " has been credited with " + earlier.setScale(2)
                    + " already. At most " + charge.amount().subtract(earlier).max(BigDecimal.ZERO).setScale(2) + " more can be credited.");
        }
        if (amount.compareTo(this.maxAmount) > 0) {
            throw new Refusal("A credit of more than " + this.maxAmount + " rupees cannot be given here. An adviser must look at this one.");
        }
        if (reason == null || reason.isBlank() || reason.length() > 200) {
            throw new Refusal("The reason must be one sentence of at most 200 characters");
        }
        return charge;
    }

}
