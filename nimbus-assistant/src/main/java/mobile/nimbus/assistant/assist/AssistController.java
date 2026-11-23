package mobile.nimbus.assistant.assist;

import java.util.Arrays;
import java.util.Comparator;
import java.util.Map;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.openai.responses.OpenAiResponsesChatOptions;
import org.springframework.ai.support.ToolCallbacks;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** The adviser asks a question about the customer on the line. The model may look things up itself. */
@RestController
public class AssistController {

    public record Question(int customerId, String question) {
    }

    /** Token counts cover every model call made for this one question. */
    public record Answer(String answer, int promptTokens, int completionTokens) {
    }

    static final String SYSTEM = """
            You are the billing assistant for Nimbus Mobile call-centre advisers. \
            The adviser has one customer on the line, and the tools already know which one. \
            You cannot look up any other customer. Answer only from tool results. \
            Amounts are in Indian rupees. Reply in at most three sentences.""";

    private final ChatClient chatClient;

    private final ToolCallback[] tools;

    public AssistController(ChatClient.Builder builder, BillingTools tools, LeanBillingTools leanTools,
            PaymentTools payments, @Value("${nimbus.assist.lean-tools:false}") boolean lean) {
        this.chatClient = builder.defaultSystem(SYSTEM).build();
        // The JVM returns a class's methods in no promised order. We sort the tools by name, so that
        // the same question is the same request, byte for byte, on every run and every machine.
        this.tools = Arrays.stream(ToolCallbacks.from(lean ? leanTools : tools, payments))
            .sorted(Comparator.comparing(tool -> tool.getToolDefinition().name()))
            .toArray(ToolCallback[]::new);
    }

    @PostMapping("/assist")
    public Answer assist(@RequestBody Question question) {
        ChatResponse response = this.chatClient.prompt()
            .options(OpenAiResponsesChatOptions.builder().reasoningEffort("low"))
            .user(question.question())
            .tools((Object[]) this.tools)
            // The customer comes from our own request. The model never sees this map and cannot change it.
            .toolContext(Map.of(BillingTools.CUSTOMER_ID, question.customerId()))
            .call()
            .chatResponse();
        Usage usage = response.getMetadata().getUsage();
        return new Answer(response.getResult().getOutput().getText(), usage.getPromptTokens(),
                usage.getCompletionTokens());
    }
}
