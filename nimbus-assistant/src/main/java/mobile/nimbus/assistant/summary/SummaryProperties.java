package mobile.nimbus.assistant.summary;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param maxOutputTokens a cap on what the model may generate for one summary, or null for none
 * @param timeout how long one attempt at the model call may take, or null for the client's default
 * @param validateSchema ask the framework to check the reply against the schema and ask again when it does not fit
 */
@ConfigurationProperties("nimbus.summary")
public record SummaryProperties(Integer maxOutputTokens, Duration timeout, boolean validateSchema) {
}
