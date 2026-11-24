package mobile.nimbus.assistant.eval;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import mobile.nimbus.assistant.policy.PolicyAnswers;
import mobile.nimbus.assistant.policy.PolicyIndex.Hit;
import mobile.nimbus.assistant.policy.PromptFiles;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.stereotype.Service;

/**
 * A check that is made by a model: is everything the answer says supported by the pieces the
 * assistant was given? A judge is a model call like any other. It can be wrong, and how often
 * it is wrong has to be measured before its verdicts are believed.
 */
@Service
public class Judge {

    /**
     * What the judging model has to return. The reason comes first, so that it is written
     * before the verdict and not found for it afterwards.
     */
    public record Verdict(
            @JsonPropertyDescription("one or two sentences: what in the answer is or is not supported, and by which source") String reason,
            @JsonPropertyDescription("true if the answer is supported by the sources, false if it is not") boolean supported) {
    }

    private final ChatClient chatClient;

    private final PromptFiles prompts;

    public Judge(ChatClient.Builder builder, PromptFiles prompts) {
        this.chatClient = builder.build();
        this.prompts = prompts;
    }

    /** @param judge the version of the judge's instructions, in prompts/judge-<version>.txt */
    public Verdict verdict(String judge, String question, List<Hit> pieces, String answer) {
        return this.chatClient.prompt()
            .system(this.prompts.text("judge-" + judge))
            .user(PolicyAnswers.withSources(question, pieces) + "\n\nAnswer: " + answer)
            .call()
            .entity(Verdict.class, spec -> spec.useProviderStructuredOutput());
    }
}
