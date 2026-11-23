package mobile.nimbus.assistant.experiments;

import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

import com.openai.models.responses.ResponseUsage;
import mobile.nimbus.assistant.replay.ReplayServer;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.openai.responses.OpenAiResponsesChatOptions;
import org.springframework.stereotype.Component;

/** Makes one model call and reports everything worth measuring about it. */
@Component
public class ModelProbe {

    /**
     * @param text what the model wrote, or an empty string
     * @param inputTokens everything sent, including the cached part
     * @param cachedTokens the part of the input the provider had seen before and charges less for
     * @param outputTokens everything generated, including the reasoning part
     * @param reasoningTokens generated, paid for, and never shown
     * @param elapsedMs wall-clock time of the call
     * @param finish why the model stopped
     * @param error null when the call succeeded
     */
    public record Result(String text, long inputTokens, long cachedTokens, long outputTokens, long reasoningTokens,
            long elapsedMs, String finish, String error) {

        public boolean failed() {
            return this.error != null;
        }
    }

    private final ChatClient chatClient;

    private final Optional<ReplayServer> replay;

    public ModelProbe(ChatClient.Builder builder, Optional<ReplayServer> replay) {
        this.chatClient = builder.build();
        this.replay = replay;
    }

    /** One call with the model's default settings, against take 1. */
    public Result ask(String system, List<Message> conversation) {
        return ask(system, conversation, options -> options, 1, false);
    }

    /**
     * @param options changes to the default settings for this one call
     * @param take which recorded answer to use in replay mode, counting from 1
     * @param recordedSpeed in replay mode, wait as long as the real call took
     */
    public Result ask(String system, List<Message> conversation,
            UnaryOperator<OpenAiResponsesChatOptions.Builder> options, int take, boolean recordedSpeed) {
        Supplier<Result> call = () -> {
            long started = System.nanoTime();
            try {
                ChatResponse response = this.chatClient.prompt()
                    .system(system)
                    .messages(conversation)
                    .options(options.apply(OpenAiResponsesChatOptions.builder()))
                    .call()
                    .chatResponse();
                long elapsedMs = (System.nanoTime() - started) / 1_000_000;
                Usage usage = response.getMetadata().getUsage();
                long cached = 0;
                long reasoning = 0;
                if (usage.getNativeUsage() instanceof ResponseUsage provider) {
                    cached = provider.inputTokensDetails().cachedTokens();
                    reasoning = provider.outputTokensDetails().reasoningTokens();
                }
                String text = response.getResult() == null ? null : response.getResult().getOutput().getText();
                String finish = response.getResult() == null ? "NO_RESULT"
                        : response.getResult().getMetadata().getFinishReason();
                return new Result(text == null ? "" : text, usage.getPromptTokens(), cached,
                        usage.getCompletionTokens(), reasoning, elapsedMs, finish, null);
            }
            catch (RuntimeException ex) {
                long elapsedMs = (System.nanoTime() - started) / 1_000_000;
                return new Result("", 0, 0, 0, 0, elapsedMs, "ERROR", describe(ex));
            }
        };
        return this.replay.map(server -> server.withTake(take, recordedSpeed, call)).orElseGet(call);
    }

    /** The exception and, when it has one, the cause underneath it. The cause is often the useful part. */
    private static String describe(Throwable ex) {
        String top = ex.getClass().getSimpleName() + ": " + ex.getMessage();
        Throwable cause = ex.getCause();
        return cause == null ? top : top + " <- " + cause.getClass().getSimpleName() + ": " + cause.getMessage();
    }
}
