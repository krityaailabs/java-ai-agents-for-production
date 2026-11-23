package mobile.nimbus.assistant.loop;

import java.util.ArrayList;
import java.util.List;

import mobile.nimbus.assistant.loop.ModelWire.Reply;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * The beginning of an agent loop, written by hand. So far it is one model call: the question
 * goes in, the model's words come out. The model has no tools yet, so it has nothing to
 * answer from.
 */
@Component
public class AgentLoop {

    static final String SYSTEM = """
            You answer questions from a Nimbus Mobile customer about their own bills, in the self-service app. \
            Nobody checks your answer before the customer reads it. \
            Answer only from what the tools return. Amounts are in Indian rupees; write them with the rupee sign. \
            If the tools cannot answer the question, say that you will pass it on to an adviser. \
            Reply in at most three short sentences, with no markdown.""";

    /** What one question came to. */
    public record Run(String answer, int modelCalls, int toolCalls, int inputTokens, int outputTokens) {
    }

    private final ModelWire wire;

    public AgentLoop(ModelWire wire) {
        this.wire = wire;
    }

    public Run run(int customerId, String question) {
        var conversation = new ArrayList<JsonNode>();
        conversation.add(ModelWire.userMessage(question));
        Reply reply = this.wire.call(SYSTEM, conversation, List.of());
        return new Run(reply.text(), 1, 0, reply.usage().inputTokens(), reply.usage().outputTokens());
    }
}
