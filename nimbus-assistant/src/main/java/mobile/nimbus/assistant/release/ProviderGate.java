package mobile.nimbus.assistant.release;

import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.CallAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.core.Ordered;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;

/**
 * Stands between a feature and the provider. A call that names its feature ({@link #FEATURE}) is
 * not sent while the provider is left alone after a failure: it fails at once with
 * {@link ProviderSkipped}, instead of waiting for a timeout that is already known. When such a call
 * fails because of the provider, the provider is left alone from then on. A call that names no
 * feature passes as it always did.
 */
public class ProviderGate implements CallAdvisor {

    /** The parameter with which a call names its feature, for example "policy-customer". */
    public static final String FEATURE = "nimbus.feature";

    /** The request attribute that says which model answered: "primary" here, "fallback" for the backup model. */
    public static final String ANSWERED_BY = "nimbus.answered-by";

    private final Provider provider;

    private final MeterRegistry meters;

    public ProviderGate(Provider provider, MeterRegistry meters) {
        this.provider = provider;
        this.meters = meters;
    }

    @Override
    public ChatClientResponse adviseCall(ChatClientRequest request, CallAdvisorChain chain) {
        if (request.context().get(FEATURE) == null) {
            return chain.nextCall(request);
        }
        if (this.provider.skipped()) {
            count("skipped");
            throw new ProviderSkipped(this.provider.remaining());
        }
        try {
            ChatClientResponse answer = chain.nextCall(request);
            count("ok");
            answeredBy(request, "primary");
            return answer;
        }
        catch (RuntimeException ex) {
            if (Provider.trouble(ex)) {
                count("failed");
                this.provider.failed();
            }
            else {
                count("refused");
            }
            throw ex;
        }
    }

    /** For the response of this web request, if the call was made for one. */
    static void answeredBy(ChatClientRequest request, String model) {
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        if (attributes != null) {
            attributes.setAttribute(ANSWERED_BY, model, RequestAttributes.SCOPE_REQUEST);
        }
    }

    private void count(String outcome) {
        this.meters.counter("nimbus.provider.calls", "outcome", outcome).increment();
    }

    @Override
    public String getName() {
        return "provider-gate";
    }

    /** The last advisor before the model is called. */
    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE - 1;
    }
}
