package mobile.nimbus.assistant.eval;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import mobile.nimbus.assistant.policy.PolicyAnswers;
import mobile.nimbus.assistant.policy.PolicyIndex.Hit;
import mobile.nimbus.assistant.policy.PromptFiles;
import mobile.nimbus.assistant.policy.Reader;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.evaluation.FactCheckingEvaluator;
import org.springframework.ai.chat.evaluation.RelevancyEvaluator;
import org.springframework.ai.document.Document;
import org.springframework.ai.evaluation.EvaluationRequest;
import org.springframework.ai.evaluation.EvaluationResponse;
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

    /** The name of the judge's check in a report. */
    public static final String CHECK = "supported";

    private final ChatClient.Builder builder;

    private final ChatClient chatClient;

    private final PromptFiles prompts;

    public Judge(ChatClient.Builder builder, PromptFiles prompts) {
        this.builder = builder;
        this.chatClient = builder.build();
        this.prompts = prompts;
    }

    /**
     * @param judge a version of our own instructions in prompts/judge-<version>.txt, or
     * "fact-checking" or "relevancy" for the two evaluators that come with the framework
     * @param reader who asked. A judge that is not told reads an adviser's answer as a customer's
     */
    public Verdict verdict(String judge, String question, Reader reader, List<Hit> pieces, String answer) {
        return switch (judge) {
            case "fact-checking" -> framework(FactCheckingEvaluator.builder(this.builder).build()
                .evaluate(request(question, pieces, answer)));
            case "relevancy" -> framework(RelevancyEvaluator.builder().chatClientBuilder(this.builder).build()
                .evaluate(request(question, pieces, answer)));
            default -> this.chatClient.prompt()
                .system(this.prompts.text("judge-" + judge))
                .user(PolicyAnswers.withSources(question, pieces) + "\nAsked by: "
                        + (reader == Reader.ADVISER ? "an adviser" : "a customer") + "\n\nAnswer: " + answer)
                .call()
                .entity(Verdict.class, spec -> spec.useProviderStructuredOutput());
        };
    }

    /** The framework's evaluators take the question, the pieces as documents, and the answer. */
    private static EvaluationRequest request(String question, List<Hit> pieces, String answer) {
        List<Document> documents = pieces.stream()
            .map(piece -> new Document("From the document \"" + piece.title() + "\", version " + piece.version() + "\n"
                    + piece.text()))
            .toList();
        return new EvaluationRequest(question, documents, answer);
    }

    /** They return a pass or a fail, and no reason. */
    private static Verdict framework(EvaluationResponse response) {
        return new Verdict(response.getFeedback() == null ? "" : response.getFeedback(), response.isPass());
    }
}
