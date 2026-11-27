package mobile.nimbus.assistant.loop;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * What one question may use at most. Three limits, because they catch different things: a
 * loop that goes round too often, a conversation that grows too large, and a provider that
 * answers too slowly.
 *
 * @param maxSteps model calls for one question
 * @param maxTokens input and output tokens for one question, all model calls together
 * @param maxDuration time for one question, from the first model call to the answer
 * @param checkAnswers hold back an answer that has an amount no tool returned. On unless it is
 *        switched off, which is meant for demonstrations only.
 * @param maxRepairs how often a held-back answer goes back to the model before the question is
 *        handed over. Each time is one more model call, inside the three limits above.
 */
@ConfigurationProperties("nimbus.loop")
public record Budget(int maxSteps, int maxTokens, Duration maxDuration, @DefaultValue("true") boolean checkAnswers,
        @DefaultValue("0") int maxRepairs) {

    /** A budget with no second try for a held-back answer. */
    public Budget(int maxSteps, int maxTokens, Duration maxDuration, boolean checkAnswers) {
        this(maxSteps, maxTokens, maxDuration, checkAnswers, 0);
    }

    @ConstructorBinding
    public Budget {
    }

}
