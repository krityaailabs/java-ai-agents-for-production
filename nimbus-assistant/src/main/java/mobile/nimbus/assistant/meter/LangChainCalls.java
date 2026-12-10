package mobile.nimbus.assistant.meter;

import dev.langchain4j.model.chat.listener.ChatModelErrorContext;
import dev.langchain4j.model.chat.listener.ChatModelListener;
import dev.langchain4j.model.chat.listener.ChatModelRequestContext;
import dev.langchain4j.model.chat.listener.ChatModelResponseContext;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.output.TokenUsage;
import io.micrometer.common.KeyValues;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationConvention;
import io.micrometer.observation.ObservationRegistry;
import org.springframework.ai.chat.observation.ChatModelObservationDocumentation.LowCardinalityKeyNames;
import org.springframework.ai.observation.conventions.AiOperationType;
import org.springframework.ai.observation.conventions.AiProvider;
import org.springframework.stereotype.Component;

/**
 * The model calls that LangChain4j makes, observed. Section 16 gave that framework a model of its
 * own, which neither Spring AI nor our wrapper sees. LangChain4j tells a listener before and after
 * every call, on the thread that makes it: the listener opens an observation with the same name and
 * the same four tags as every other model call, and closes it with the provider's token counts.
 */
@Component
public class LangChainCalls implements ChatModelListener {

    private static final String OPEN = LangChainCalls.class.getName();

    private static final Convention CONVENTION = new Convention();

    private final ObservationRegistry registry;

    public LangChainCalls(ObservationRegistry registry) {
        this.registry = registry;
    }

    /** One call, as LangChain4j reports it. */
    public static final class Call extends Observation.Context {

        private final String requestModel;

        private String responseModel;

        private TokenUsage usage;

        Call(String requestModel) {
            this.requestModel = requestModel;
        }

        public String requestModel() {
            return this.requestModel;
        }

        /** The model that answered, or "none" while nobody has. */
        public String responseModel() {
            return this.responseModel == null ? "none" : this.responseModel;
        }

        /** What the provider counted, as LangChain4j passes it on; null when nobody answered. */
        public TokenUsage usage() {
            return this.usage;
        }
    }

    @Override
    public void onRequest(ChatModelRequestContext request) {
        String model = request.chatRequest().parameters() == null ? null : request.chatRequest().parameters().modelName();
        var call = new Call(model == null ? "unknown" : model);
        request.attributes().put(OPEN, Observation.createNotStarted(CONVENTION, () -> call, this.registry).start());
    }

    @Override
    public void onResponse(ChatModelResponseContext response) {
        if (!(response.attributes().remove(OPEN) instanceof Observation observation)) {
            return;
        }
        Call call = (Call) observation.getContext();
        ChatResponse answer = response.chatResponse();
        call.responseModel = answer.modelName();
        call.usage = answer.tokenUsage();
        observation.stop();
    }

    @Override
    public void onError(ChatModelErrorContext error) {
        if (error.attributes().remove(OPEN) instanceof Observation observation) {
            observation.error(error.error());
            observation.stop();
        }
    }

    static final class Convention implements ObservationConvention<Call> {

        @Override
        public String getName() {
            return ModelCall.NAME;
        }

        @Override
        public String getContextualName(Call call) {
            return AiOperationType.CHAT.value() + " " + call.requestModel();
        }

        @Override
        public KeyValues getLowCardinalityKeyValues(Call call) {
            return KeyValues.of(LowCardinalityKeyNames.AI_OPERATION_TYPE.asString(), AiOperationType.CHAT.value(),
                    LowCardinalityKeyNames.AI_PROVIDER.asString(), AiProvider.OPENAI.value(),
                    LowCardinalityKeyNames.REQUEST_MODEL.asString(), call.requestModel(),
                    LowCardinalityKeyNames.RESPONSE_MODEL.asString(), call.responseModel());
        }

        @Override
        public boolean supportsContext(Observation.Context context) {
            return context instanceof Call;
        }
    }
}
