package mobile.nimbus.assistant.team;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.openai.responses.OpenAiResponsesChatOptions;
import org.springframework.stereotype.Component;

/**
 * The same two specialists behind a router, the design of section 6: one model call names
 * who the question is for, and code does the rest. Nobody rewrites the question, and nobody
 * rewrites the answers. When a question is for both, each specialist gets the whole question,
 * and the customer gets both answers, one after the other.
 */
@Component
public class FrontDoor implements Design {

    private static final Logger log = LoggerFactory.getLogger(FrontDoor.class);

    /** Who a question is for. */
    public enum For {

        BILLS, RULES, BOTH, NOBODY

    }

    /** What the sorting call returns. The provider holds the model to this shape. */
    public record Sorted(@JsonPropertyDescription("BILLS, RULES, BOTH or NOBODY, as defined in the instructions") For who) {
    }

    static final String NOBODY = "I cannot answer this here, so I have passed your question on to an adviser. "
            + "You do not need to ask again.";

    private final ChatClient sorter;

    private final Specialists specialists;

    public FrontDoor(ChatClient.Builder builder, TeamParts parts, Specialists specialists) {
        this.sorter = builder.clone().defaultSystem(parts.instructions("front-door-v1")).build();
        this.specialists = specialists;
    }

    @Override
    public String name() {
        return "router";
    }

    @Override
    public Reply answer(int customerId, String question) {
        // The one decision a model makes here: who. No tool is offered, and no bill is in the prompt.
        Sorted sorted;
        try {
            sorted = this.sorter.prompt()
                .options(OpenAiResponsesChatOptions.builder().reasoningEffort("low"))
                .user(question)
                .call()
                .entity(Sorted.class, spec -> spec.useProviderStructuredOutput());
        }
        catch (RuntimeException failed) {
            // A sorting call that fails sends the question to nobody: the customer is told it is passed on.
            sorted = null;
        }
        For who = Optional.ofNullable(sorted).map(Sorted::who).orElse(For.NOBODY);
        log.info("TEAM router: {} for: {}", who, question);
        var hops = new ArrayList<String>(List.of("router -> " + who));
        var answers = new ArrayList<String>();
        if (who == For.BILLS || who == For.BOTH) {
            answers.add(this.specialists.bills(customerId, question).answer());
        }
        if (who == For.RULES || who == For.BOTH) {
            try {
                answers.add(this.specialists.rules(question).answer());
            }
            catch (RuntimeException failed) {
                // As in every other design, a specialist that fails becomes a sentence, here one for the customer.
                answers.add(NOBODY);
            }
        }
        return new Reply(answers.isEmpty() ? NOBODY : String.join(" ", answers), who.name(), hops);
    }

}
