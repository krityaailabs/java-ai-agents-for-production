package mobile.nimbus.assistant.loop;

import java.util.ArrayList;
import java.util.List;

import mobile.nimbus.assistant.assist.ToolRefusal;
import mobile.nimbus.assistant.loop.ModelWire.Reply;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * The agent loop, written by hand: call the model; if it asks for tools, run them and tell
 * it the results; call it again; stop when it answers in words.
 */
@Component
public class AgentLoop {

    private static final Logger log = LoggerFactory.getLogger(AgentLoop.class);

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

    private final List<Tool> tools;

    public AgentLoop(ModelWire wire, List<Tool> tools) {
        this.wire = wire;
        // In a fixed order, so that the same question is the same request on every run.
        this.tools = tools.stream().sorted((one, two) -> one.name().compareTo(two.name())).toList();
    }

    public Run run(int customerId, String question) {
        var conversation = new ArrayList<JsonNode>();
        conversation.add(ModelWire.userMessage(question));
        int modelCalls = 0;
        int toolCalls = 0;
        int inputTokens = 0;
        int outputTokens = 0;
        while (true) {
            Reply reply = this.wire.call(SYSTEM, conversation, this.tools);
            modelCalls++;
            inputTokens += reply.usage().inputTokens();
            outputTokens += reply.usage().outputTokens();
            if (reply.toolCalls().isEmpty()) {
                return new Run(reply.text(), modelCalls, toolCalls, inputTokens, outputTokens);
            }
            // The model's own items go back into the conversation unchanged, then one result for each call.
            conversation.addAll(reply.items());
            for (JsonNode call : reply.toolCalls()) {
                toolCalls++;
                conversation.add(ModelWire.toolResult(call.path("call_id").asString(), result(call, customerId)));
            }
        }
    }

    private String result(JsonNode call, int customerId) {
        String name = call.path("name").asString();
        Tool tool = this.tools.stream().filter(one -> one.name().equals(name)).findFirst().orElseThrow();
        JsonNode arguments = ModelWire.JSON.readTree(call.path("arguments").asString());
        log.info("LOOP tool {}({}) for customer {}", name, call.path("arguments").asString(), customerId);
        try {
            return tool.call(arguments, customerId);
        }
        catch (ToolRefusal refusal) {
            return refusal.getMessage();
        }
        catch (RuntimeException failed) {
            // A first attempt at handling a failing tool. Lecture 7.3 shows what this sentence does.
            log.warn("LOOP tool {} failed: {}", name, failed.toString());
            return "The tool failed. Please try again.";
        }
    }
}
