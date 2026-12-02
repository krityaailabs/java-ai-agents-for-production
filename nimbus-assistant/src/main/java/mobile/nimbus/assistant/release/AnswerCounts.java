package mobile.nimbus.assistant.release;

import io.micrometer.core.instrument.MeterRegistry;
import mobile.nimbus.assistant.policy.PolicyAnswers;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;

/**
 * Counts every answer from the policy documents as it leaves the service: was something found,
 * and which model wrote it. An answer of the backup model gets a note that says so. A release of
 * new instructions is judged by these counts, on real questions, beside the old instructions. Two headers say the same for one answer, for a person
 * who looks at one request.
 */
@ControllerAdvice
public class AnswerCounts implements ResponseBodyAdvice<PolicyAnswers.Answer> {

    private final MeterRegistry meters;

    private final String prompt;

    public AnswerCounts(MeterRegistry meters, @Value("${nimbus.policies.prompt}") String prompt) {
        this.meters = meters;
        this.prompt = prompt;
    }

    @Override
    public boolean supports(MethodParameter returnType, Class<? extends HttpMessageConverter<?>> converterType) {
        return PolicyAnswers.Answer.class.equals(returnType.getParameterType());
    }

    @Override
    public PolicyAnswers.Answer beforeBodyWrite(PolicyAnswers.Answer answer, MethodParameter returnType, MediaType contentType,
            Class<? extends HttpMessageConverter<?>> converterType, ServerHttpRequest request, ServerHttpResponse response) {
        if (answer == null) {
            return null;
        }
        // "none" when no model was asked: nothing in the documents was near the question.
        String model = answeredBy();
        if ("fallback".equals(model) && answer.found()
                && answer.answer().replace(PolicyAnswers.ADVISERS_ONLY, "").isBlank()) {
            // Seen in the recordings of this section: the local model said it had found the rule and
            // wrote nothing. The adviser gets the sources, and is told to read them.
            answer = new PolicyAnswers.Answer(NO_ANSWER_FROM_THE_BACKUP, false, answer.sources());
        }
        // The customers' channel and the advisers' are counted apart: they read different documents.
        this.meters.counter("nimbus.policy.answers", "path", request.getURI().getPath(), "found", String.valueOf(answer.found()),
                "model", model).increment();
        response.getHeaders().set("X-Nimbus-Prompt", this.prompt);
        response.getHeaders().set("X-Nimbus-Model", model);
        if ("fallback".equals(model) && answer.found()) {
            // An adviser reads this before the customer hears it, and has to know how much to trust it.
            return new PolicyAnswers.Answer(answer.answer() + " " + FROM_THE_BACKUP, true, answer.sources());
        }
        return answer;
    }

    /** What an adviser reads when the local model wrote an empty answer. */
    public static final String NO_ANSWER_FROM_THE_BACKUP = "The backup model wrote no answer while our usual model is down. "
            + "Read the sources below.";

    /** The note under an answer of the local model. Its answers were measured: see the report of section 24. */
    public static final String FROM_THE_BACKUP = "[Written by the backup model while our usual model is down. Check it against the sources before you use it.]";

    private static String answeredBy() {
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        Object model = attributes == null ? null : attributes.getAttribute(ProviderGate.ANSWERED_BY, RequestAttributes.SCOPE_REQUEST);
        return model == null ? "none" : model.toString();
    }
}
