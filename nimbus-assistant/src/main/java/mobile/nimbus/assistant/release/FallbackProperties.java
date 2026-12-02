package mobile.nimbus.assistant.release;

import java.time.Duration;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * The model on our own machine that answers when the provider cannot.
 *
 * @param features the features whose calls the local model may answer when the provider fails. A
 *     feature names itself in its code; one that is not listed fails as it did before
 * @param model the name of the local model, as Ollama lists it
 * @param baseUrl where Ollama listens
 * @param timeout how long one answer of the local model may take
 * @param force send every call that is allowed a fallback to the local model, provider or not. For drills
 *     and for measuring the local model; never needed in normal running
 */
@ConfigurationProperties("nimbus.fallback")
public record FallbackProperties(@DefaultValue List<String> features, String model, String baseUrl, @DefaultValue("60s") Duration timeout, boolean force) {
}
