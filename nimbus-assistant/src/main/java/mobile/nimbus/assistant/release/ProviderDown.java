package mobile.nimbus.assistant.release;

import com.openai.errors.OpenAIIoException;
import com.openai.errors.OpenAIRetryableException;
import com.openai.errors.OpenAIServiceException;
import io.micrometer.core.instrument.MeterRegistry;
import mobile.nimbus.assistant.policy.PolicyController;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * What a person asking about our rules gets when the provider cannot answer and no other model may:
 * a sentence that says so, and when to try again. Not a page of server errors, and not what the
 * provider said about itself.
 */
@RestControllerAdvice(assignableTypes = PolicyController.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
public class ProviderDown {

    private static final Logger log = LoggerFactory.getLogger(ProviderDown.class);

    /** The shape of an answer, so that the app shows it where it shows answers. */
    public record Unavailable(String answer, boolean found) {
    }

    static final String SORRY = "I cannot answer questions about our rules just now. Please try again in a few minutes, "
            + "or an adviser can help you.";

    private final Provider provider;

    private final MeterRegistry meters;

    public ProviderDown(Provider provider, MeterRegistry meters) {
        this.provider = provider;
        this.meters = meters;
    }

    /**
     * The provider was not reached, took too long, was broken or overloaded, or did not let us in.
     * Which failures those are is decided in one place, Provider.trouble, for the gate and for this
     * answer alike. A failure that is not the provider's (a request it called wrong, for example)
     * is thrown again, and stays the server error that it is.
     */
    @ExceptionHandler({ OpenAIServiceException.class, OpenAIIoException.class, OpenAIRetryableException.class })
    public ResponseEntity<Unavailable> unavailable(RuntimeException ex) {
        if (!Provider.trouble(ex)) {
            throw ex;
        }
        this.provider.failed();
        this.meters.counter("nimbus.policy.unavailable").increment();
        log.warn("POLICY the provider failed and this question may not go to another model: {}", Provider.firstLine(ex));
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
            .header(HttpHeaders.RETRY_AFTER, String.valueOf(this.provider.skipFor().toSeconds()))
            .body(new Unavailable(SORRY, false));
    }

    /** The provider failed a moment ago and is not asked yet: the same answer, without waiting for it. */
    @ExceptionHandler(ProviderSkipped.class)
    public ResponseEntity<Unavailable> skipped(ProviderSkipped ex) {
        this.meters.counter("nimbus.policy.unavailable").increment();
        long seconds = Math.max(1, (ex.remaining().toMillis() + 999) / 1000);
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
            .header(HttpHeaders.RETRY_AFTER, String.valueOf(seconds))
            .body(new Unavailable(SORRY, false));
    }
}
