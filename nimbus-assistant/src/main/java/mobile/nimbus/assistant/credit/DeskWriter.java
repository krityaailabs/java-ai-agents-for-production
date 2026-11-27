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

    private final McpWire wire;

    public DeskWriter(@Value("${nimbus.tools.url:http://localhost:8085/mcp}") String url,
            @Value("${nimbus.tools.timeout:3s}") Duration timeout, @Qualifier("creditDeskTokens") AccessTokens tokens) {
        // A wire of the desk's own: the same server as the model's tools, and another token.
        this.wire = new McpWire(url, timeout, tokens, "nimbus-credit-desk");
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
        JsonNode result = this.wire.callTool("applyCredit", arguments, credit.customerId(), Map.of(APPROVED_BY, credit.decidedBy(), REFERENCE, credit.reference()));
        if (result.path("isError").asBoolean(false)) {
            StringBuilder said = new StringBuilder();
            result.path("content").forEach(part -> said.append(part.path("text").asString("")));
            if (said.toString().strip().equals(COULD_NOT_FETCH)) {
                // Not a no. The server asked billing and got no answer that it could use.
                throw new IllegalStateException("The tools server could not say whether billing took the credit");
            }
            throw new ToolRefusal(said.toString().strip());
        }
    }

}
