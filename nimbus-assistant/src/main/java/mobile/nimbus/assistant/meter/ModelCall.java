package mobile.nimbus.assistant.meter;

import io.micrometer.common.KeyValues;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationConvention;
import mobile.nimbus.assistant.loop.ModelWire.Reply;
import org.springframework.ai.chat.observation.ChatModelObservationDocumentation.LowCardinalityKeyNames;
import org.springframework.ai.chat.observation.DefaultChatModelObservationConvention;
import org.springframework.ai.observation.conventions.AiOperationType;
import org.springframework.ai.observation.conventions.AiProvider;

/**
 * One call of our hand-written loop to the model, as an observation. It has the name and the
 * low-cardinality keys that Spring AI gives its own chat model calls, so that one meter, and one
 * query, covers the calls of both.
 */
public final class ModelCall extends Observation.Context {

    /** The name of Spring AI's chat model observations: gen_ai.client.operation. */
    static final String NAME = new DefaultChatModelObservationConvention().getName();

    private final String requestModel;

    private Reply reply;

    ModelCall(String requestModel) {
        this.requestModel = requestModel;
    }

    public String requestModel() {
        return this.requestModel;
    }

    /** What came back; null while the call is going, or when it threw. */
    public Reply reply() {
        return this.reply;
    }

    void reply(Reply reply) {
        this.reply = reply;
    }

    /** The model that the provider says answered, or "none" when nobody answered. */
    public String responseModel() {
        return this.reply == null || this.reply.usage().model() == null ? "none" : this.reply.usage().model();
    }

    static final class Convention implements ObservationConvention<ModelCall> {

        @Override
        public String getName() {
            return NAME;
        }

        @Override
        public String getContextualName(ModelCall call) {
            return AiOperationType.CHAT.value() + " " + call.requestModel();
        }

        @Override
        public KeyValues getLowCardinalityKeyValues(ModelCall call) {
            return KeyValues.of(LowCardinalityKeyNames.AI_OPERATION_TYPE.asString(), AiOperationType.CHAT.value(),
                    LowCardinalityKeyNames.AI_PROVIDER.asString(), AiProvider.OPENAI.value(),
                    LowCardinalityKeyNames.REQUEST_MODEL.asString(), call.requestModel(),
                    LowCardinalityKeyNames.RESPONSE_MODEL.asString(), call.responseModel());
        }

        @Override
        public boolean supportsContext(Observation.Context context) {
            return context instanceof ModelCall;
        }
    }
}
