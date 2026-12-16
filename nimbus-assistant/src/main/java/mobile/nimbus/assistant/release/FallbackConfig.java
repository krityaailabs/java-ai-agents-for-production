package mobile.nimbus.assistant.release;

import java.util.Set;

import io.micrometer.core.instrument.MeterRegistry;
import mobile.nimbus.assistant.replay.ReplayProperties;
import org.springframework.ai.chat.client.ChatClientCustomizer;
import org.springframework.ai.ollama.OllamaChatModel;
import org.springframework.ai.ollama.api.OllamaApi;
import org.springframework.ai.ollama.api.OllamaChatOptions;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.HttpClientSettings;
import org.springframework.boot.http.client.HttpRedirects;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.retry.RetryPolicy;
import org.springframework.core.retry.RetryTemplate;
import org.springframework.web.client.RestClient;

/**
 * The local model and the advisor that turns to it. The local model is not a bean of its own: a
 * second chat model in the context would be offered to every part of the service.
 */
@Configuration(proxyBeanMethods = false)
public class FallbackConfig {

    @Bean
    Fallback fallback(FallbackProperties properties, ReplayProperties replay, MeterRegistry meters) {
        // In replay and record mode the local model is reached through the replay server, under
        // /local/, like the provider: a lab answers from recordings with no Ollama, and a record
        // pass saves what the local model said (nimbus.replay.local-upstream says where it is).
        boolean replaying = replay.mode() != null && !"off".equals(replay.mode());
        String url = replaying ? "http://localhost:" + replay.port() + "/local" : properties.baseUrl();
        var api = OllamaApi.builder()
            .baseUrl(url)
            .restClientBuilder(RestClient.builder()
                .requestFactory(ClientHttpRequestFactoryBuilder.jdk()
                    .build(HttpClientSettings.defaults().withReadTimeout(properties.timeout()).withRedirects(HttpRedirects.DONT_FOLLOW))))
            .build();
        var local = OllamaChatModel.builder()
            .ollamaApi(api)
            // No retries: without this, Spring AI retries a backup that hangs, with growing waits,
            // and an adviser would wait many minutes instead of one read timeout.
            .retryTemplate(new RetryTemplate(RetryPolicy.withMaxRetries(0)))
            .options(OllamaChatOptions.builder().model(properties.model()).build())
            .build();
        return new Fallback(local, properties.model(), Set.copyOf(properties.features()), properties.force(), meters);
    }

    /** Every ChatClient of this service gets the advisor. It does nothing for a call of a feature that is not listed. */
    @Bean
    ChatClientCustomizer fallbackForAllowedCalls(Fallback fallback) {
        return builder -> builder.defaultAdvisors(fallback);
    }
}
