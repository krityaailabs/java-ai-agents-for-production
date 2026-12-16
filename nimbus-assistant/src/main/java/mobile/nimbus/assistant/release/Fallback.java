package mobile.nimbus.assistant.release;

import java.time.Duration;
import java.util.Set;

import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.ChatModelCallAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.ollama.api.OllamaChatOptions;
import org.springframework.core.Ordered;

/**
 * Sits in front of the provider's gate on every ChatClient of this service. A call of a feature that
 * nimbus.fallback.features lists goes to the local model when the provider fails, or when the gate
 * says that the provider is being left alone. Every other call fails as it always did: whether a
 * weaker model may answer is decided for each feature, from what it was measured to do.
 */
public class Fallback implements CallAdvisor {

    /** When both models are down and the gate gave no time of its own: the gate's usual window. */
    static final Duration BOTH_DOWN_RETRY_AFTER = Duration.ofSeconds(30);

    /** The answers that go to a customer with nobody in between. */
    static final String FOR_CUSTOMERS = "policy-customer";

    private static final Logger log = LoggerFactory.getLogger(Fallback.class);

    private final ChatModelCallAdvisor local;

    private final String localModel;

    private final Set<String> features;

    private final boolean force;

    private final MeterRegistry meters;

    /**
     * @param features the features whose calls the local model may answer
     * @param force send every call of those features to the local model, and leave the provider alone. For drills
     */
    public Fallback(ChatModel local, String localModel, Set<String> features, boolean force, MeterRegistry meters) {
        this.local = ChatModelCallAdvisor.builder().chatModel(local).build();
        this.localModel = localModel;
        if (features.contains(FOR_CUSTOMERS)) {
            // Section 24 measured it: a weaker model's answer needs a person who checks it before a customer hears it.
            throw new IllegalArgumentException("nimbus.fallback.features must not name " + FOR_CUSTOMERS
                    + ": no customer is answered by the backup model");
        }
        this.features = Set.copyOf(features);
        this.force = force;
        this.meters = meters;
    }

    @Override
    public ChatClientResponse adviseCall(ChatClientRequest request, CallAdvisorChain chain) {
        if (!this.features.contains(String.valueOf(request.context().get(ProviderGate.FEATURE)))) {
            return chain.nextCall(request);
        }
        Duration retryAfter = BOTH_DOWN_RETRY_AFTER;
        if (!this.force) {
            try {
                return chain.nextCall(request);
            }
            catch (RuntimeException ex) {
                if (!Provider.trouble(ex)) {
                    throw ex;
                }
                if (ex instanceof ProviderSkipped skipped) {
                    retryAfter = skipped.remaining();
                }
                else {
                    log.warn("FALLBACK the provider failed ({}); the local model answers", Provider.firstLine(ex));
                }
            }
        }
        try {
            ChatClientResponse answer = this.local.adviseCall(onLocalModel(request), chain);
            count("ok");
            ProviderGate.answeredBy(request, "fallback");
            return answer;
        }
        catch (RuntimeException ex) {
            count("failed");
            log.warn("FALLBACK the local model failed too: {}", Provider.firstLine(ex));
            throw new BackupDown(retryAfter, ex);
        }
    }

    /** The same messages, with the options of the local model. The schema of a typed answer is set by the advisor that calls it. */
    private ChatClientRequest onLocalModel(ChatClientRequest request) {
        var options = OllamaChatOptions.builder().model(this.localModel).build();
        return request.mutate().prompt(request.prompt().mutate().chatOptions(options).build()).build();
    }

    private void count(String outcome) {
        this.meters.counter("nimbus.fallback.calls", "outcome", outcome).increment();
    }

    @Override
    public String getName() {
        return "fallback";
    }

    /** Outside the provider's gate, so that a call the gate stops can still be answered here. */
    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE - 2;
    }
}
