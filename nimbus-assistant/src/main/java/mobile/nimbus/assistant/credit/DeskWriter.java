package mobile.nimbus.assistant.credit;

import java.time.Duration;
import java.util.Map;

import mobile.nimbus.assistant.access.AccessTokens;
import mobile.nimbus.assistant.assist.ToolRefusal;
import mobile.nimbus.assistant.credit.Credits.Credit;
import mobile.nimbus.assistant.loop.McpWire;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Writes a credit through the tools server, with the token of the credit desk. The tool it calls
 * is never shown to a model, so it has no pin: a pin is for words that a model reads.
 */
@Component
public class DeskWriter implements CreditWriter {

    /** The entry of a request's _meta that names the person who approved. The tools server reads it. */
    static final String APPROVED_BY = "mobile.nimbus/approvedBy";

    /** The entry of a request's _meta that holds our own name for the credit. Billing writes a name once. */
    static final String REFERENCE = "mobile.nimbus/reference";

    /** The sentence with which the tools server says that it could not reach billing. See RemoteTool. */
    static final String COULD_NOT_FETCH = "This information cannot be fetched at the moment. Do not guess it.";

    /** The entry of a request's _meta that says how long the desk waits for the answer, in milliseconds (section 17). */
    static final String BUDGET = "mobile.nimbus/budgetMillis";

    /** The tools server's sentence for a write it did not start because the desk would have stopped waiting. In the contract. */
    static final String NO_TIME = "There is not enough time left to write this credit. Nothing was written.";

    /** Section 17: the same for a reversal. */
    static final String NO_TIME_TO_REVERSE = "There is not enough time left to take this credit back. Nothing was changed.";

    /**
     * Section 17: the tools server turned the desk away (its token, or its scope). Sure, and nothing was written; not a no
     * about the credit, and not billing's fault. Neither asked again nor counted against billing: a person must look.
     */
    public static class NotAllowed extends RuntimeException {

        public NotAllowed(String message, Throwable cause) {
            super(message, cause);
        }

    }

    /**
     * Section 17: the tools server gave no answer that says whether billing wrote the change. The one failure that the
     * desk asks again for, and that counts against billing. A type of its own, so that an IllegalStateException from a
     * bug of ours is neither asked again nor counted.
     */
    public static class OutcomeUnknown extends IllegalStateException {

        public OutcomeUnknown(String message) {
            super(message);
        }

        public OutcomeUnknown(String message, Throwable cause) {
            super(message, cause);
        }

    }

    /** The tools server did not start the write. Unlike a lost answer, this one is sure: nothing was written. */
    public static class NotStarted extends RuntimeException {

        NotStarted() {
            super("The tools server did not start the write: not enough time was left");
        }

    }

    private final McpWire wire;

    /** What the desk tells the tools server it will wait: its own wait, less a margin for the way there and back. */
    private final long budgetMillis;

    public DeskWriter(@Value("${nimbus.tools.url:http://localhost:8085/mcp}") String url,
            @Value("${nimbus.credits.desk.timeout}") Duration timeout, @Value("${nimbus.credits.desk.margin}") Duration margin,
            @Qualifier("creditDeskTokens") AccessTokens tokens) {
        // A wire of the desk's own: the same server as the model's tools, another token, and a wait of its own (section 17).
        this.wire = new McpWire(url, timeout, tokens, "nimbus-credit-desk");
        this.budgetMillis = timeout.minus(margin).toMillis();
    }

    @Override
    public void write(Credit credit) {
        // What is written is what was checked and decided on: the bill, the charge and the amount of the row, which the
        // model proposed, the tools server checked against billing, and a person saw. Nothing a model says now.
        // The reference of the proposal goes with it. Whoever sends this again sends the same reference.
        ObjectNode arguments = Credits.JSON.createObjectNode()
            .put("billId", credit.billId())
            .put("chargeCode", credit.chargeCode())
            .put("amount", credit.amount())
            // Billing's own record gets a sentence of ours. The model's reason stays with us, in the trail.
            .put("reason", "Asked for by the customer in the app, checked, and approved by an adviser.");
        // Beside them, how long the desk waits. The tools server starts no write that could end after that.
        JsonNode result;
        try {
            result = this.wire.callTool("applyCredit", arguments, credit.customerId(), Map.of(APPROVED_BY, credit.decidedBy(),
                    REFERENCE, credit.reference(), BUDGET, this.budgetMillis));
        }
        catch (McpWire.Refused refused) {
            throw new NotAllowed("The tools server turned the desk away: " + refused.getMessage(), refused);
        }
        catch (RuntimeException noAnswer) {
            // Section 17: no answer that says what happened. A timeout, a refused connection, an error of the protocol, a
            // page from a proxy in between: whether the credit was written is not known, and asking again is safe.
            throw new OutcomeUnknown("The tools server gave no answer that says whether the credit was written", noAnswer);
        }
        if (result.path("isError").asBoolean(false)) {
            StringBuilder said = new StringBuilder();
            result.path("content").forEach(part -> said.append(part.path("text").asString("")));
            if (said.toString().strip().equals(NO_TIME)) {
                // Not a no either, and not unknown: the server says for sure that it wrote nothing.
                throw new NotStarted();
            }
            if (said.toString().strip().equals(COULD_NOT_FETCH)) {
                // Not a no. The server asked billing and got no answer that it could use.
                throw new OutcomeUnknown("The tools server could not say whether billing took the credit");
            }
            throw new ToolRefusal(said.toString().strip());
        }
    }

    /** Section 17: takes back a credit that was written under the proposal's reference. The same answers as a write. */
    @Override
    public void reverse(Credit credit) {
        ObjectNode arguments = Credits.JSON.createObjectNode()
            .put("billId", credit.billId())
            .put("reason", "Taken back by an adviser: the credit should not have been given.");
        JsonNode result;
        try {
            result = this.wire.callTool("reverseCredit", arguments, credit.customerId(), Map.of(APPROVED_BY, credit.reversalBy(),
                    REFERENCE, credit.reference(), BUDGET, this.budgetMillis));
        }
        catch (McpWire.Refused refused) {
            throw new NotAllowed("The tools server turned the desk away: " + refused.getMessage(), refused);
        }
        catch (RuntimeException noAnswer) {
            throw new OutcomeUnknown("The tools server gave no answer that says whether the credit was taken back", noAnswer);
        }
        if (result.path("isError").asBoolean(false)) {
            StringBuilder said = new StringBuilder();
            result.path("content").forEach(part -> said.append(part.path("text").asString("")));
            if (said.toString().strip().equals(NO_TIME_TO_REVERSE)) {
                throw new NotStarted();
            }
            if (said.toString().strip().equals(COULD_NOT_FETCH)) {
                throw new OutcomeUnknown("The tools server could not say whether billing took the credit back");
            }
            throw new ToolRefusal(said.toString().strip());
        }
    }

}
