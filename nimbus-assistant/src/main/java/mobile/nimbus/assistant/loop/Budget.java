package mobile.nimbus.assistant.loop;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * What one question may use at most. Three limits, because they catch different things: a
 * loop that goes round too often, a conversation that grows too large, and a provider that
 * answers too slowly.
 *
 * @param maxSteps model calls for one question
 * @param maxTokens input and output tokens for one question, all model calls together
 * @param maxDuration time for one question, from the first model call to the answer
 */
@ConfigurationProperties("nimbus.loop")
public record Budget(int maxSteps, int maxTokens, Duration maxDuration) {
}
