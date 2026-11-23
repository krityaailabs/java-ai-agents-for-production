package mobile.nimbus.assistant.byhand;

import com.openai.errors.OpenAIServiceException;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.openai.responses.OpenAiResponsesChatOptions;
import org.springframework.stereotype.Component;

/** The same contract, kept by the framework's client instead of our own. */
@Component
public class SpringAiModelClient implements ModelClient {

    private final ChatClient chatClient;

    public SpringAiModelClient(ChatClient.Builder builder) {
        this.chatClient = builder.build();
    }

    @Override
    public Reply ask(String instructions, String input) {
        try {
            ChatResponse response = this.chatClient.prompt()
                .system(instructions)
                .user(input)
                .options(OpenAiResponsesChatOptions.builder().reasoningEffort("low"))
                .call()
                .chatResponse();
            Usage usage = response.getMetadata().getUsage();
            String finish = response.getResult().getMetadata().getFinishReason();
            if ("LENGTH".equals(finish)) {
                return new Reply.CutOff(finish, usage.getCompletionTokens());
            }
            return new Reply.Answer(response.getResult().getOutput().getText(), usage.getPromptTokens(),
                    usage.getCompletionTokens());
        }
        catch (OpenAIServiceException ex) {
            return new Reply.Failed(ex.statusCode(), ex.getMessage());
        }
        catch (RuntimeException ex) {
            return new Reply.Failed(0, ex.getClass().getSimpleName() + ": " + ex.getMessage());
        }
    }
}
